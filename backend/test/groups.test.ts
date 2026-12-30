import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import type { AddressInfo } from "node:net";
import { after, before, test } from "node:test";
import { WebSocket } from "ws";
import { createApp } from "../src/app.ts";
import { Store } from "../src/store.ts";

const secrets = { livekitKey: "APItest", livekitSecret: "s".repeat(64) };
const store = new Store(":memory:");
const app = createApp(store, secrets, "ws://192.168.1.2:7880");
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
const login = (crew: Login) => ({ authorization: `Bearer ${crew.id}.${crew.secret}` });

async function call(crew: Login, method: string, path: string, body?: unknown) {
  const res = await fetch(`http://127.0.0.1:${port}${path}`, {
    method, headers: login(crew), ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  return { status: res.status, body: (await res.json()) as any };
}

function crewOf<Names extends string[]>(...names: Names): { [K in keyof Names]: Login } {
  const crew = names.map((name) => store.addCrew(name));
  const team = store.createTeam(crew[0]!.id, "Stage", "");
  for (const other of crew.slice(1)) store.addMember(other.id, team.id);
  return crew as unknown as { [K in keyof Names]: Login };
}
async function newGroup(owner: Login, name: string, members: Login[]): Promise<string> {
  const id = randomUUID();
  const made = await call(owner, "POST", "/groups", { id, name, members: members.map((m) => m.id) });
  assert.equal(made.status, 200);
  return id;
}

/** A phone that keeps what it receives, as the app does. */
async function phone(crew: Login, after = 0) {
  const socket = new WebSocket(`ws://127.0.0.1:${port}/live`, { headers: login(crew) });
  phones.push(socket);
  const texts: string[] = [];
  const state = { last: after, chats: new Set<string>(), groups: [] as any[], refused: [] as string[] };
  socket.on("message", (data) => {
    const message = JSON.parse(String(data));
    if (message.type === "messages") {
      for (const m of message.messages) {
        texts.push(m.text);
        state.last = Math.max(state.last, m.seq);
        state.chats.add(m.chat);
      }
    }
    if (message.type === "groups") state.groups = message.groups;
    if (message.type === "refused") state.refused.push(message.id);
    socket.emit("change");
  });
  await once(socket, "open");
  socket.send(JSON.stringify({ type: "sync", after }));
  const until = async (what: string, done: () => boolean) => {
    const signal = AbortSignal.timeout(3000);
    while (!done()) await once(socket, "change", { signal }).catch(() => assert.fail(`timed out: ${what}, has ${texts}`));
  };
  return {
    socket, state, texts, until,
    say: (chat: string, text: string, id: string = randomUUID()) =>
      socket.send(JSON.stringify({ type: "send", id, chat, text })),
    has: (...expected: string[]) =>
      until(expected.join(), () => texts.length >= expected.length).then(() => assert.deepEqual(texts, expected)),
  };
}

test("messages reach only the people in the chat", async () => {
  const [sam, asha, lena] = crewOf("Sam", "Asha", "Lena");
  const group = await newGroup(sam, "Sound", [asha]);
  const [s, a, l] = [await phone(sam), await phone(asha), await phone(lena)];
  s.say(`group:${group}`, "hello group");
  await a.has("hello group");
  a.say(`crew:${sam.id}`, "just you");
  await s.has("hello group", "just you");
  assert.deepEqual([...s.state.chats], [`group:${group}`, `crew:${asha.id}`]);
  assert.deepEqual([...a.state.chats], [`group:${group}`, `crew:${sam.id}`]);

  l.say(`group:${group}`, "let me in");
  l.say(`crew:${lena.id}`, "to myself");
  await l.until("refusals", () => l.state.refused.length === 2);
  s.say(`crew:${lena.id}`, "hi Lena");
  await l.has("hi Lena");
  const strangers = crewOf("Zed");
  const z = await phone(strangers[0]);
  z.say(`crew:${sam.id}`, "other team");
  await z.until("refusal", () => z.state.refused.length === 1);
});

test("messages sent out of range arrive once and in order", async () => {
  const [sam, asha] = crewOf("Sam", "Asha");
  const s = await phone(sam);
  let a = await phone(asha);
  const chat = `crew:${asha.id}`;
  s.say(chat, "one");
  await a.has("one");
  const last = a.state.last;
  a.socket.terminate();

  for (const text of ["two", "three"]) s.say(chat, text);
  const id = randomUUID();
  s.say(chat, "four", id);
  s.say(chat, "four", id); // The reply was lost, so the phone sent it again.
  await s.until("own copies", () => s.texts.length === 5);

  a = await phone(asha, last);
  await a.has("two", "three", "four");
  s.say(chat, "five");
  await a.has("two", "three", "four", "five");
});

test("catches up on more than one batch", async () => {
  const [sam, asha] = crewOf("Sam", "Asha");
  const key = `pair:${[sam.id, asha.id].sort().join(":")}`;
  const sent = Array.from({ length: 450 }, (_, i) => `m${i}`);
  for (const text of sent) store.addMessage(randomUUID(), key, sam.id, text);
  await (await phone(asha)).has(...sent);
});

test("new members don't see earlier messages, and people who leave get no more", async () => {
  const [sam, asha, lena] = crewOf("Sam", "Asha", "Lena");
  const group = await newGroup(sam, "Lights", [asha]);
  const chat = `group:${group}`;
  const [s, a] = [await phone(sam), await phone(asha)];
  s.say(chat, "before");
  await a.has("before");
  await call(asha, "POST", `/groups/${group}/members`, { members: [lena.id] });
  const l = await phone(lena);
  await l.until("group", () => l.state.groups.length === 1);
  s.say(chat, "after");
  await l.has("after");

  assert.equal((await call(asha, "DELETE", `/groups/${group}/members/${asha.id}`)).status, 200);
  await a.until("group gone", () => a.state.groups.length === 0);
  s.say(chat, "without Asha");
  await l.has("after", "without Asha");
  assert.deepEqual(a.texts, ["before", "after"]);
});

test("only the owner manages a group, and it passes on when they leave", async () => {
  const [sam, asha, lena] = crewOf("Sam", "Asha", "Lena");
  const group = await newGroup(sam, "Stage", [asha, lena]);
  const at = `/groups/${group}`;
  assert.equal((await call(asha, "PATCH", at, { name: "Mine" })).status, 403);
  assert.equal((await call(asha, "DELETE", `${at}/members/${lena.id}`)).status, 403);
  assert.equal((await call(asha, "DELETE", at)).status, 403);
  assert.equal((await call(sam, "PATCH", at, { name: "Main stage" })).body.name, "Main stage");
  assert.equal((await call(sam, "DELETE", `${at}/members/${lena.id}`)).status, 200);
  assert.equal((await call(lena, "POST", `${at}/members`, { members: [lena.id] })).status, 404);

  await call(sam, "DELETE", `${at}/members/${sam.id}`);
  assert.equal(store.group(group)?.owner, asha.id);
  assert.equal((await call(asha, "DELETE", at)).status, 200);
  assert.equal(store.group(group), null);
});

test("creating a group is safe to repeat, and checks what it is given", async () => {
  const [sam, asha] = crewOf("Sam", "Asha");
  const stranger = crewOf("Zed")[0];
  const id = randomUUID();
  const body = { id, name: "Sound", members: [asha.id] };
  const first = await call(sam, "POST", "/groups", body);
  assert.deepEqual((await call(sam, "POST", "/groups", body)).body, first.body);
  assert.deepEqual(first.body, { id, name: "Sound", colour: 0, owner: sam.id, members: [sam.id, asha.id] });
  assert.equal((await call(stranger, "POST", "/groups", { ...body, members: [] })).status, 404);
  assert.equal((await call(sam, "POST", "/groups", { ...body, id: randomUUID(), members: [stranger.id] })).status, 400);
  assert.equal((await call(sam, "POST", "/groups", { ...body, id: randomUUID(), name: " " })).status, 400);
  await newGroup(sam, "Lights", []);
  assert.deepEqual((await call(sam, "GET", "/team/crew")).body.groups.map((g: any) => [g.name, g.colour]), [["Lights", 1], ["Sound", 0]]);
});
