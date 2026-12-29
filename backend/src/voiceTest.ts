import { createHash, timingSafeEqual } from "node:crypto";
import { AccessToken } from "livekit-server-sdk";
import type { Secrets } from "./config.ts";
import { HttpError, text } from "./http.ts";

export const ROOM = "voice-test";

const sha = (s: string) => createHash("sha256").update(s).digest();

/** Phase 1 only: one shared room and join code. Phase 5 replaces it with calls for each group. */
export async function voiceTestToken(body: Record<string, unknown>, secrets: Secrets, livekitUrl: string) {
  const { deviceId, joinSecret } = body;
  if (typeof joinSecret !== "string" || !timingSafeEqual(sha(joinSecret), sha(secrets.joinSecret))) {
    throw new HttpError(401, "Wrong join code");
  }
  const name = text(body, "name", 40);
  if (typeof deviceId !== "string" || !/^[\w-]{8,64}$/.test(deviceId)) throw new HttpError(400, "Invalid deviceId");
  // Lasts a full shift, so a phone can rejoin after long Wi-Fi gaps.
  const token = new AccessToken(secrets.livekitKey, secrets.livekitSecret, { identity: deviceId, name, ttl: "16h" });
  token.addGrant({ roomJoin: true, room: ROOM, canPublish: true, canSubscribe: true });
  return { url: livekitUrl, token: await token.toJwt(), room: ROOM };
}
