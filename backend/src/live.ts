import type { IncomingMessage, Server } from "node:http";
import { STATUS_CODES } from "node:http";
import { WebSocketServer, type WebSocket } from "ws";
import { signedIn } from "./auth.ts";
import { HttpError } from "./http.ts";
import type { Crew, Store } from "./store.ts";

/** "away" means on shift but unreachable, shown as "Out of range". */
export type Status = "on" | "away" | "off";

/** The phone closes with this code when the crew member goes off shift. Any other ending is "away". */
export const OFF_SHIFT = 4000;
/** Sent to a phone's older connection when the same phone connects again. */
const REPLACED = 4001;

export interface Live {
  crewOf(teamId: string): (Crew & { status: Status })[];
  /** Sends everyone on shift in the team the current crew list. */
  teamChanged(teamId: string): void;
}

/**
 * One WebSocket per phone on shift, at /live. Who is on shift is kept in memory only, so after a
 * server restart each phone counts as off shift until it reconnects a few seconds later.
 */
export function startLive(server: Server, store: Store, pingMs = 3_000): Live {
  const sockets = new Map<string, WebSocket>();
  const away = new Set<string>();
  const wss = new WebSocketServer({ noServer: true, maxPayload: 16 * 1024 });

  const live: Live = {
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
  };

  function connected(socket: WebSocket, crewId: string, teamId: string): void {
    sockets.get(crewId)?.close(REPLACED);
    sockets.set(crewId, socket);
    away.delete(crewId);
    live.teamChanged(teamId);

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
