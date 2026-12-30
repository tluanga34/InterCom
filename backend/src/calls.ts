import { AccessToken, RoomServiceClient } from "livekit-server-sdk";
import { chatFor, readers } from "./chat.ts";
import type { Secrets } from "./config.ts";
import type { Crew, Store } from "./store.ts";

interface InRoom {
  startedAt: number;
  /** Crew ids, first to join first. */
  people: string[];
}

interface GroupCall extends InRoom {
  startedBy: string;
  /** What the phones of people who aren't in the call last said. */
  reports: Map<string, string>;
  /** People who were in the call and no longer are. */
  left: Set<string>;
}

/** What the calls need from LiveKit. A room is named after its chat's key in the database. */
export interface Media {
  rooms(): Promise<Map<string, InRoom>>;
  remove(room: string, crewId: string): Promise<void>;
}

export function liveKitMedia(url: string, secrets: Secrets): Media {
  const client = new RoomServiceClient(url, secrets.livekitKey, secrets.livekitSecret);
  return {
    async rooms() {
      const rooms = (await client.listRooms()).filter((room) => room.name.startsWith("group:"));
      const entries = rooms.map(async (room): Promise<[string, InRoom]> => {
        const people = (await client.listParticipants(room.name)).sort((a, b) => Number(a.joinedAt - b.joinedAt));
        return [room.name, { startedAt: Number(room.creationTime) * 1000, people: people.map((p) => p.identity) }];
      });
      return new Map(await Promise.all(entries));
    },
    remove: (room, crewId) => client.removeParticipant(room, crewId),
  };
}

/** Lasts a full shift, so a phone can rejoin after long Wi-Fi gaps. */
export async function callToken(crew: Crew, room: string, secrets: Secrets): Promise<string> {
  const { id: identity, name } = crew;
  const token = new AccessToken(secrets.livekitKey, secrets.livekitSecret, { identity, name, ttl: "16h" });
  token.addGrant({ roomJoin: true, room, canPublish: true, canSubscribe: true });
  return token.toJwt();
}

/** What a phone that isn't in the call says about it. "none" takes back what it said before. */
const REPORTS = ["ringing", "joining", "declined", "missed", "busy", "none"];

/**
 * Knows who is in each group call, by asking LiveKit every second. That is always right, even after either
 * server restarts, and a call lasts for as long as anyone is in it.
 */
export class Calls {
  private readonly calls = new Map<string, GroupCall>();
  private readonly store: Store;
  private readonly media: Media | undefined;
  /** Chats whose call has ended. LiveKit keeps the empty room for a while, so its age says nothing about the next call. */
  private readonly ended = new Set<string>();
  private failing = false;

  constructor(store: Store, media: Media | undefined) {
    this.store = store;
    this.media = media;
  }

  /** How many group calls are going on. */
  get count(): number {
    return this.calls.size;
  }

  /** Whether LiveKit answered the last time. */
  get working(): boolean {
    return !!this.media && !this.failing;
  }

  /** The calls this person can join, named as their phone knows them. */
  for(crewId: string) {
    return [...this.calls]
      .filter(([key]) => readers(this.store, key).includes(crewId))
      .map(([key, call]) => ({
        chat: chatFor(crewId, key),
        // Not a time of day, because the phones' clocks can differ.
        seconds: Math.max(0, Math.round((Date.now() - call.startedAt) / 1000)),
        startedBy: call.startedBy,
        people: call.people,
        /** For people who aren't in the call. Whether they are on shift is in the crew list. */
        statuses: { ...Object.fromEntries([...call.left].map((id) => [id, "left"])), ...Object.fromEntries(call.reports) },
      }));
  }

  /** Notes what a phone says about a call it isn't in. Returns whether that is news to the others. */
  report(key: string, crewId: string, state: unknown): boolean {
    const call = this.calls.get(key);
    if (!call || call.people.includes(crewId) || typeof state !== "string" || !REPORTS.includes(state)) return false;
    if (state === "none") return call.reports.delete(crewId);
    if (call.reports.get(crewId) === state) return false;
    call.reports.set(crewId, state);
    return true;
  }

  /** Returns the chats whose calls have changed. */
  async refresh(): Promise<string[]> {
    if (!this.media) return [];
    let rooms: Map<string, InRoom>;
    try {
      rooms = await this.media.rooms();
      this.failing = false;
    } catch (err) {
      if (!this.failing) console.error(`Can't ask LiveKit about calls: ${(err as Error).message}`);
      this.failing = true;
      return []; // Keep what we know.
    }
    const changed: string[] = [];
    for (const key of new Set([...this.calls.keys(), ...rooms.keys()])) {
      const before = this.calls.get(key);
      const allowed = readers(this.store, key);
      const room = rooms.get(key);
      // A voice token lasts all shift, so also catch anyone who comes back with an old one.
      for (const crewId of room?.people ?? []) {
        if (!allowed.includes(crewId)) this.media.remove(key, crewId).catch(() => {});
      }
      const now = room && { ...room, people: room.people.filter((crewId) => allowed.includes(crewId)) };
      if (!now?.people.length) {
        if (this.calls.delete(key)) {
          this.ended.add(key);
          changed.push(key);
        }
      } else if (before?.people.join() !== now.people.join()) {
        const startedAt = before?.startedAt ?? (this.ended.has(key) ? Date.now() : now.startedAt);
        const { reports, left } = before ?? { reports: new Map<string, string>(), left: new Set<string>() };
        for (const crewId of before?.people ?? []) if (!now.people.includes(crewId)) left.add(crewId);
        for (const crewId of now.people) {
          left.delete(crewId);
          reports.delete(crewId);
        }
        this.calls.set(key, { ...now, startedAt, startedBy: before?.startedBy ?? now.people[0]!, reports, left });
        changed.push(key);
      }
    }
    return changed;
  }

  /** After a private call. The phones also leave by themselves, so they may already be gone. */
  hangUp(key: string, crewIds: string[]): void {
    for (const crewId of crewIds) this.media?.remove(key, crewId).catch(() => {});
  }

  /** For someone who has left the group, or was removed from it. */
  async remove(key: string, crewId: string): Promise<void> {
    if (!this.calls.get(key)?.people.includes(crewId)) return;
    await this.media?.remove(key, crewId).catch((err: Error) => console.error(`Can't end their call: ${err.message}`));
  }
}
