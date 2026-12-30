import type { IncomingMessage, Server } from "node:http";
import { STATUS_CODES } from "node:http";
import { WebSocketServer, type WebSocket } from "ws";
import { signedIn } from "./auth.ts";
import type { Calls } from "./calls.ts";
import { chatFor, chatKey, readers } from "./chat.ts";
import { HttpError, text } from "./http.ts";
import { PrivateCalls } from "./privateCalls.ts";
import type { Crew, Message, Store } from "./store.ts";

/** "away" means on shift but unreachable, shown as "Out of range". */
export type Status = "on" | "away" | "off";

/** The phone closes with this code when the crew member goes off shift. Any other ending is "away". */
export const OFF_SHIFT = 4000;
/** Sent to a phone's older connection when the same phone connects again. */
const REPLACED = 4001;
/** Left, was removed, or the team was deleted. The phone clears the team at once. */
export const NOT_IN_TEAM = 4003;
/** How many missed messages go in one packet. */
const BATCH = 200;

export interface Live {
  anyoneOnShift(): boolean;
  crewOf(teamId: string): (Crew & { status: Status })[];
  /** Sends everyone on shift in the team the current crew list. */
  teamChanged(teamId: string): void;
  /** Sends everyone on shift in the team its name, description, token and owner. */
  teamEdited(teamId: string): void;
  /** Disconnects people who are no longer in the team, and ends their private calls. */
  drop(crewIds: string[]): void;
  /** Sends each of these people their current groups. */
  groupsChanged(crewIds: string[]): void;
  /** Sends each of these people the calls they can join. */
  callsChanged(crewIds: string[]): void;
  /** Whether the private chat with this key has an answered call. */
  inPrivateCall(key: string): boolean;
}

/**
 * One WebSocket per phone on shift, at /live. Who is on shift is kept in memory only, so after a
 * server restart each phone counts as off shift until it reconnects a few seconds later.
 */
export function startLive(server: Server, store: Store, calls: Calls, pingMs = 3_000): Live {
  const sockets = new Map<string, WebSocket>();
  /** Phones that have caught up. Others get no new messages, or they would skip the ones they missed. */
  const synced = new WeakSet<WebSocket>();
  const away = new Set<string>();
  const wss = new WebSocketServer({ noServer: true, maxPayload: 16 * 1024 });

  const privateCalls = new PrivateCalls({
    isOn: (id) => sockets.has(id),
    isAway: (id) => away.has(id),
    tell: (id, message) => sockets.get(id)?.send(JSON.stringify(message)),
    hangUp: (key, crewIds) => calls.hangUp(key, crewIds),
  });

  const live: Live = {
    anyoneOnShift: () => sockets.size > 0,
    inPrivateCall: (key) => privateCalls.isAnswered(key),
    crewOf: (teamId) =>
      store.crewIn(teamId).map((crew) => ({
        ...crew,
        status: sockets.has(crew.id) ? "on" : away.has(crew.id) ? "away" : "off",
      })),
    teamChanged(teamId) {
      const crew = live.crewOf(teamId);
      const message = JSON.stringify({ type: "crew", crew });
      for (const { id } of crew) sockets.get(id)?.send(message);
    },
    teamEdited(teamId) {
      for (const { id } of store.crewIn(teamId)) sendTeam(id);
    },
    drop(crewIds) {
      for (const id of crewIds) {
        const socket = sockets.get(id);
        sockets.delete(id);
        away.delete(id);
        privateCalls.disconnected(id, true);
        socket?.close(NOT_IN_TEAM);
      }
    },
    groupsChanged(crewIds) {
      for (const id of crewIds) sockets.get(id)?.send(JSON.stringify({ type: "groups", groups: store.groupsOf(id) }));
      live.callsChanged(crewIds); // Which calls they can join depends on their groups.
    },
    callsChanged(crewIds) {
      for (const id of crewIds) sockets.get(id)?.send(JSON.stringify({ type: "calls", calls: calls.for(id) }));
    },
  };

  const sendTeam = (crewId: string) =>
    sockets.get(crewId)?.send(JSON.stringify({ type: "team", team: store.teamOf(crewId) }));

  const sendMessages = (socket: WebSocket, crewId: string, messages: Message[]) =>
    socket.send(
      JSON.stringify({ type: "messages", messages: messages.map((m) => ({ ...m, chat: chatFor(crewId, m.chat) })) }),
    );

  function received(socket: WebSocket, crewId: string, data: string): void {
    if (sockets.get(crewId) !== socket) return; // Replaced, or no longer in the team.
    let body: Record<string, unknown>;
    try {
      body = Object(JSON.parse(data));
    } catch {
      return;
    }
    if (body.type === "sync") {
      let after = Number.isSafeInteger(body.after) ? (body.after as number) : 0;
      let batch: Message[];
      do {
        batch = store.messagesAfter(crewId, after, BATCH);
        sendMessages(socket, crewId, batch); // An empty one tells the phone that it is up to date.
        after = batch.at(-1)?.seq ?? after;
      } while (batch.length === BATCH);
      synced.add(socket);
      return;
    }
    const { id } = body;
    if (typeof id !== "string" || !/^[\w-]{16,64}$/.test(id)) return;
    if (body.type === "answer") privateCalls.answer(id, crewId);
    else if (body.type === "end") privateCalls.end(id, crewId);
    else if (body.type === "call") {
      try {
        const key = chatKey(store, crewId, body.chat);
        if (key.startsWith("pair:")) privateCalls.start(id, key, crewId);
      } catch (err) {
        if (!(err instanceof HttpError)) throw err;
        socket.send(JSON.stringify({ type: "private", call: null, ended: { id, reason: "off-shift" } }));
      }
    } else if (body.type === "send") {
      try {
        const key = chatKey(store, crewId, body.chat);
        const { message, isNew } = store.addMessage(id, key, crewId, text(body, "text", 2000));
        if (message.sender !== crewId) throw new HttpError(409, "That message id is taken");
        // The sender gets its own message back, which confirms that it was delivered.
        for (const reader of new Set([crewId, ...(isNew ? readers(store, key) : [])])) {
          const phone = sockets.get(reader);
          if (phone && (synced.has(phone) || reader === crewId)) sendMessages(phone, reader, [message]);
        }
      } catch (err) {
        if (!(err instanceof HttpError)) console.error(err);
        const error = err instanceof HttpError ? err.message : "Server error";
        // Only a refusal is final. After a server error the phone tries again later.
        if (err instanceof HttpError) socket.send(JSON.stringify({ type: "refused", id, error }));
      }
    }
  }

  function connected(socket: WebSocket, crewId: string, teamId: string): void {
    sockets.get(crewId)?.close(REPLACED);
    sockets.set(crewId, socket);
    away.delete(crewId);
    privateCalls.connected(crewId); // First, so that it can't undo a call started a moment later.
    sendTeam(crewId);
    live.teamChanged(teamId);
    live.groupsChanged([crewId]);
    socket.on("message", (data) => received(socket, crewId, String(data)));

    // A phone that walks out of range never says goodbye, so ask it regularly.
    let missed = 0;
    socket.on("pong", () => (missed = 0));
    const timer = setInterval(() => {
      if (++missed > 3) socket.terminate();
      else socket.ping();
    }, pingMs);

    socket.on("error", (err) => console.error(`Phone connection error: ${err.message}`));
    socket.on("close", (code) => {
      clearInterval(timer);
      if (sockets.get(crewId) !== socket) return; // Already replaced by a newer connection.
      sockets.delete(crewId);
      if (code !== OFF_SHIFT) away.add(crewId);
      privateCalls.disconnected(crewId, code === OFF_SHIFT);
      live.teamChanged(teamId);
    });
  }

  server.on("upgrade", (req: IncomingMessage, stream, head) => {
    stream.on("error", () => stream.destroy());
    try {
      if (req.url !== "/live") throw new HttpError(404, "Not found");
      const crew = signedIn(store, req);
      const team = store.teamOf(crew.id);
      if (!team) throw new HttpError(403, "Join a team first");
      wss.handleUpgrade(req, stream, head, (socket) => connected(socket, crew.id, team.id));
    } catch (err) {
      const status = err instanceof HttpError ? err.status : 500;
      if (status === 500) console.error(err);
      stream.end(`HTTP/1.1 ${status} ${STATUS_CODES[status]}\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`);
    }
  });
  return live;
}
