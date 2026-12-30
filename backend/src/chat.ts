import { HttpError } from "./http.ts";
import type { Store } from "./store.ts";

/**
 * How a phone names a chat: "group:<group id>" or "crew:<the other person's id>".
 * In the database a private chat has one key for both people: "pair:<lower id>:<higher id>".
 */
export function chatKey(store: Store, crewId: string, chat: unknown): string {
  const [, kind, id] = /^(group|crew):([\w-]{1,64})$/.exec(typeof chat === "string" ? chat : "") ?? [];
  if (kind === "group" && store.isInGroup(id!, crewId)) return `group:${id}`;
  if (kind === "crew" && id !== crewId) {
    const team = store.teamOf(crewId);
    if (team && store.teamOf(id!)?.id === team.id) return `pair:${[crewId, id].sort().join(":")}`;
  }
  throw new HttpError(403, "You're not in that chat");
}

/** Everyone in the chat with this key. */
export function readers(store: Store, key: string): string[] {
  const [kind, ...ids] = key.split(":");
  return kind === "pair" ? ids : (store.group(ids[0]!)?.members ?? []);
}

/** The chat's name as this person's phone knows it. */
export function chatFor(crewId: string, key: string): string {
  const [kind, a, b] = key.split(":");
  return kind === "pair" ? `crew:${a === crewId ? b : a}` : key;
}
