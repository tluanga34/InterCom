import type { IncomingMessage } from "node:http";
import { HttpError } from "./http.ts";
import type { Crew, Store } from "./store.ts";

/** Phones send "Authorization: Bearer <crew id>.<secret>". */
export function signedIn(store: Store, req: IncomingMessage): Crew {
  const [, id, secret] = /^Bearer ([\w-]+)\.([\w-]+)$/.exec(req.headers.authorization ?? "") ?? [];
  const crew = id && secret ? store.findCrew(id, secret) : null;
  if (!crew) throw new HttpError(401, "This phone isn't signed in");
  return crew;
}
