import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { test } from "node:test";
import { TokenVerifier } from "livekit-server-sdk";
import { Calls, callToken, type Media } from "../src/calls.ts";
import { chatKey } from "../src/chat.ts";
import { Store } from "../src/store.ts";

const secrets = { livekitKey: "APItest", livekitSecret: "s".repeat(64) };
const store = new Store(":memory:");
const [sam, asha, lena] = ["Sam", "Asha", "Lena"].map((name) => store.addCrew(name)) as [any, any, any];
const team = store.createTeam(sam.id, "Stage", "");
store.addMember(asha.id, team.id);
store.addMember(lena.id, team.id);
const [sound, lights] = [randomUUID(), randomUUID()];
store.createGroup(sound, team.id, sam.id, "Sound", [asha.id]);
store.createGroup(lights, team.id, lena.id, "Lights", [sam.id]);

/** A stand-in for LiveKit. */
function fake() {
  const rooms: Record<string, string[]> = {};
  const removed: string[] = [];
  let down = false;
  const media: Media = {
    async rooms() {
      if (down) throw new Error("no answer");
      return new Map(Object.entries(rooms).map(([key, people]) => [key, { startedAt: Date.now() - 60_000, people }]));
    },
    async remove(room, crewId) {
      removed.push(`${room} ${crewId}`);
    },
  };
  return { rooms, removed, media, setDown: (value: boolean) => (down = value) };
}

test("follows who is in each call, and shows only calls you can join", async () => {
  const { rooms, media, setDown } = fake();
  const calls = new Calls(store, media);
  const key = `group:${sound}`;
  assert.deepEqual(await calls.refresh(), []);
  rooms[key] = [asha.id];
  rooms[`group:${lights}`] = [lena.id];
  assert.deepEqual((await calls.refresh()).sort(), [key, `group:${lights}`].sort());
  assert.deepEqual(calls.for(asha.id), [{ chat: key, seconds: 60, startedBy: asha.id, people: [asha.id], statuses: {} }]);
  assert.equal(calls.for(sam.id).length, 2);
  assert.deepEqual(await calls.refresh(), [], "nothing changed");

  rooms[key] = [sam.id]; // Asha started it and has left.
  assert.deepEqual(await calls.refresh(), [key]);
  assert.deepEqual(calls.for(asha.id)[0]?.startedBy, asha.id);

  setDown(true);
  assert.deepEqual(await calls.refresh(), []);
  assert.equal(calls.for(asha.id).length, 1, "still known while LiveKit doesn't answer");
  setDown(false);

  rooms[key] = [];
  assert.deepEqual(await calls.refresh(), [key]);
  assert.deepEqual(calls.for(asha.id), []);

  rooms[key] = [sam.id]; // LiveKit still has the old room.
  await calls.refresh();
  assert.deepEqual([calls.for(asha.id)[0]?.seconds, calls.for(asha.id)[0]?.startedBy], [0, sam.id], "a new call");
});

test("passes on what the phones that aren't in the call say", async () => {
  const { rooms, media } = fake();
  const calls = new Calls(store, media);
  const key = `group:${sound}`;
  const statuses = () => calls.for(asha.id)[0]?.statuses;
  assert.equal(calls.report(key, sam.id, "ringing"), false, "no call yet");
  rooms[key] = [asha.id];
  await calls.refresh();
  assert.equal(calls.report(key, sam.id, "ringing"), true);
  assert.equal(calls.report(key, sam.id, "ringing"), false, "not news");
  assert.equal(calls.report(key, sam.id, "anything"), false);
  assert.equal(calls.report(key, asha.id, "declined"), false, "she is in the call");
  assert.deepEqual(statuses(), { [sam.id]: "ringing" });

  rooms[key] = [asha.id, sam.id];
  await calls.refresh();
  assert.deepEqual(statuses(), {});
  rooms[key] = [asha.id];
  await calls.refresh();
  assert.deepEqual(statuses(), { [sam.id]: "left" });
  calls.report(key, sam.id, "busy");
  assert.deepEqual(statuses(), { [sam.id]: "busy" });
  calls.report(key, sam.id, "none");
  assert.deepEqual(statuses(), { [sam.id]: "left" });

  rooms[key] = [];
  await calls.refresh();
  rooms[key] = [asha.id];
  await calls.refresh();
  assert.deepEqual(statuses(), {}, "a new call starts afresh");
});

test("takes people out of the call when they leave the group", async () => {
  const { rooms, removed, media } = fake();
  const calls = new Calls(store, media);
  const key = `group:${sound}`;
  rooms[key] = [sam.id, asha.id];
  await calls.refresh();
  await calls.remove(key, lena.id);
  await calls.remove(key, asha.id);
  assert.deepEqual(removed, [`${key} ${asha.id}`]);
});

test("gives tokens only for your own chats", async () => {
  assert.throws(() => chatKey(store, lena.id, `group:${sound}`), /not in that chat/);
  const room = chatKey(store, asha.id, `group:${sound}`);
  const claims = await new TokenVerifier(secrets.livekitKey, secrets.livekitSecret).verify(await callToken(asha, room, secrets));
  assert.equal(claims.sub, asha.id);
  assert.equal(claims.video?.room, `group:${sound}`);
});
