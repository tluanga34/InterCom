import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtempSync, rmSync } from "node:fs";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { after, before, test } from "node:test";
import { WebSocket } from "ws";
import { createApp } from "../src/app.ts";
import type { Media } from "../src/calls.ts";
import { NOT_IN_TEAM } from "../src/live.ts";
import { Store } from "../src/store.ts";

const store = new Store(":memory:");
/** Stands in for LiveKit. */
const rooms = new Map<string, string[]>();
const kicked: string[] = [];
const media: Media = {
  rooms: async () => new Map([...rooms].map(([key, people]) => [key, { startedAt: Date.now(), people }])),
  async remove(room, crewId) {
    kicked.push(crewId);
    rooms.set(room, (rooms.get(room) ?? []).filter((id) => id !== crewId));
  },
};
const app = createApp(store, { livekitKey: "APItest", livekitSecret: "s".repeat(64) }, "ws://192.168.1.2:7880", media);
const phones: WebSocket[] = [];
let port = 0;
before(async () => {
  app.listen(0, "127.0.0.1");
  await once(app, "listening");
  port = (app.address() as AddressInfo).port;
});
after(() => {
  for (const phone of phones) phone.terminate();
  app.close();
});

type Login = { id: string; secret: string };
const headers = (crew: Login) => ({ authorization: `Bearer ${crew.id}.${crew.secret}` });
async function call(crew: Login, method: string, path: string, body?: unknown) {
  const res = await fetch(`http://127.0.0.1:${port}${path}`, {
    method, headers: headers(crew), ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  return { status: res.status, body: (await res.json()) as any };
}
/** A phone on shift, with the latest message of each type. */
async function phone(crew: Login) {
  const socket = new WebSocket(`ws://127.0.0.1:${port}/live`, { headers: headers(crew) });
  phones.push(socket);
  const latest: Record<string, any> = {};
  socket.on("message", (data) => {
    const message = JSON.parse(String(data));
    latest[message.type] = message;
    socket.emit("news");
  });
  const closed = once(socket, "close").then(([code]) => code as number);
  await once(socket, "open");
  const until = async (check: () => boolean) => {
    while (!check()) await once(socket, "news", { signal: AbortSignal.timeout(3000) });
  };
  return { socket, latest, closed, until, say: (m: object) => socket.send(JSON.stringify(m)) };
}
function newTeam() {
  const [sam, asha, ben] = ["Sam", "Asha", "Ben"].map((name) => store.addCrew(name)) as [any, any, any];
  const team = store.createTeam(sam.id, "Stage", "");
  store.addMember(asha.id, team.id);
  store.addMember(ben.id, team.id);
  return { sam, asha, ben, team };
}

test("only the owner edits the team, and every phone sees it", async () => {
  const { sam, asha, team } = newTeam();
  const ashaPhone = await phone(asha);
  assert.equal((await call(asha, "PATCH", "/team", { name: "Mine", description: "" })).status, 403);
  assert.equal((await call(asha, "POST", "/team/token")).status, 403);
  assert.equal((await call(asha, "DELETE", "/team")).status, 403);
  assert.equal((await call(sam, "PATCH", "/team", { name: " ", description: "" })).status, 400);
  await call(sam, "PATCH", "/team", { name: "River", description: "Main" });
  await ashaPhone.until(() => ashaPhone.latest.team?.team.name === "River");
  assert.equal((await call(sam, "POST", "/team/token")).status, 200);
  await ashaPhone.until(() => ashaPhone.latest.team.team.token !== team.token);
  const jo = store.addCrew("Jo");
  assert.equal((await call(jo, "POST", "/teams/join", { token: team.token })).status, 404);
  assert.equal((await call(jo, "POST", "/teams/join", { token: ashaPhone.latest.team.team.token })).status, 200);
});

test("a removed phone loses everything at once and can't come back", async () => {
  const { sam, asha, ben, team } = newTeam();
  const group = randomUUID();
  await call(asha, "POST", "/groups", { id: group, name: "Sound", members: [sam.id, ben.id] });
  store.addMessage(randomUUID(), `pair:${[sam.id, asha.id].sort().join(":")}`, sam.id, "private");
  const [samPhone, ashaPhone] = [await phone(sam), await phone(asha)];
  rooms.set(`group:${group}`, [asha.id, sam.id]);
  await samPhone.until(() => samPhone.latest.calls?.calls[0]?.people.length === 2);

  assert.equal((await call(ben, "DELETE", `/team/members/${asha.id}`)).status, 403);
  assert.equal((await call(sam, "DELETE", `/team/members/${asha.id}`)).status, 200);
  assert.equal(await ashaPhone.closed, NOT_IN_TEAM);
  assert.ok(kicked.includes(asha.id));
  await samPhone.until(() => samPhone.latest.crew.crew.length === 2 && samPhone.latest.team.team.token !== team.token);
  const [left] = samPhone.latest.groups.groups;
  assert.deepEqual([left.owner, left.members.includes(asha.id)], [sam.id, false], "her group has a new owner");
  assert.deepEqual(store.messagesAfter(sam.id, 0, 10), [], "their private chat is gone");

  for (const [method, path] of [["GET", "/me"], ["GET", "/team/crew"], ["POST", "/calls"], ["POST", "/teams/join"]]) {
    assert.equal((await call(asha, method!, path!, method === "POST" ? { token: team.token } : undefined)).status, 401);
  }
  const fresh = store.addCrew("Asha again");
  assert.equal((await call(fresh, "POST", "/teams/join", { token: team.token })).status, 404);

  // Coming straight back to the call with a voice token from before.
  kicked.length = 0;
  rooms.set(`group:${group}`, [sam.id, asha.id]);
  for (let i = 0; i < 60 && !kicked.length; i++) await new Promise((r) => setTimeout(r, 50));
  assert.deepEqual(kicked, [asha.id]);
  rooms.clear();
});

test("leaving keeps the login and token, and passes the team on", async () => {
  const { sam, asha, ben, team } = newTeam();
  const [samPhone, ashaPhone] = [await phone(sam), await phone(asha)];
  const id = randomUUID();
  ashaPhone.say({ type: "call", id, chat: `crew:${sam.id}` });
  await samPhone.until(() => samPhone.latest.private?.call?.incoming);
  assert.equal((await call(sam, "DELETE", `/team/members/${sam.id}`)).status, 200);
  assert.equal(await samPhone.closed, NOT_IN_TEAM);
  await ashaPhone.until(() => ashaPhone.latest.private.call === null);
  assert.equal(store.teamOf(asha.id)?.owner, asha.id);
  assert.equal(store.teamOf(asha.id)?.token, team.token);
  assert.equal((await call(sam, "POST", "/teams/join", { token: team.token })).status, 200);
  assert.equal(store.teamOf(sam.id)?.owner, asha.id, "coming back doesn't take it over");

  for (const crew of [sam, asha, ben]) await call(crew, "DELETE", `/team/members/${crew.id}`);
  assert.equal(store.findTeamByToken(team.token), null, "the last one out deletes it");
});

test("deleting a team clears every phone, and leaves other teams alone", async () => {
  const [one, two] = [newTeam(), newTeam()];
  for (const { sam, asha } of [one, two]) {
    const id = randomUUID();
    await call(sam, "POST", "/groups", { id, name: "Sound", members: [asha.id] });
    store.addMessage(randomUUID(), `group:${id}`, sam.id, "hello");
  }
  const [ashaPhone, other] = [await phone(one.asha), await phone(two.asha)];
  assert.equal((await call(two.sam, "DELETE", `/team/members/${one.asha.id}`)).status, 404);
  assert.equal((await call(one.sam, "DELETE", "/team")).status, 200);
  assert.equal(await ashaPhone.closed, NOT_IN_TEAM);
  assert.deepEqual([store.teamOf(one.ben.id), store.groupsOf(one.asha.id), store.messagesAfter(one.asha.id, 0, 9)], [null, [], []]);
  assert.equal((await call(one.asha, "POST", "/teams", { name: "New" })).status, 200, "she can start another");
  assert.equal(other.socket.readyState, WebSocket.OPEN);
  assert.equal(store.messagesAfter(two.asha.id, 0, 9).length, 1);
});

test("an older database gets owners", () => {
  const dir = mkdtempSync(join(tmpdir(), "intercomm-"));
  const path = join(dir, "test.db");
  const made = new Store(path);
  const [sam, asha] = [made.addCrew("Sam"), made.addCrew("Asha")];
  const team = made.createTeam(sam.id, "Stage", "");
  made.addMember(asha.id, team.id);
  made.close();
  const old = new DatabaseSync(path); // Back to version 2, after its creator had left.
  old.exec("PRAGMA foreign_keys = OFF; ALTER TABLE teams DROP COLUMN owner; PRAGMA user_version = 2;");
  old.prepare("DELETE FROM memberships WHERE crew_id = ?").run(sam.id);
  old.close();
  const now = new Store(path);
  assert.equal(now.teamOf(asha.id)?.owner, asha.id);
  now.close();
  rmSync(dir, { recursive: true });
});
