import { AccessToken, RoomServiceClient } from "livekit-server-sdk";
import { chatFor, readers } from "./chat.ts";
import type { Secrets } from "./config.ts";
import type { Crew, Store } from "./store.ts";

interface InRoom {
  startedAt: number;
  /** Crew ids, first to join first. */
  people: string[];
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

/**
 * Knows who is in each group call, by asking LiveKit every second. That is always right, even after either
 * server restarts, and a call lasts for as long as anyone is in it.
 */
export class Calls {
  private readonly calls = new Map<string, InRoom & { startedBy: string }>();
  private readonly store: Store;
  private readonly media: Media | undefined;
  private failing = false;

  constructor(store: Store, media: Media | undefined) {
    this.store = store;
    this.media = media;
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
      }));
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
        if (this.calls.delete(key)) changed.push(key);
      } else if (before?.people.join() !== now.people.join()) {
        this.calls.set(key, { ...now, startedBy: before?.startedBy ?? now.people[0]! });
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
