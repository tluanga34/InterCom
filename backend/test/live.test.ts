import assert from "node:assert/strict";
import { once } from "node:events";
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import { after, before, test } from "node:test";
import { WebSocket } from "ws";
import { createApp } from "../src/app.ts";
import { Calls } from "../src/calls.ts";
import { OFF_SHIFT, startLive } from "../src/live.ts";
import { Store } from "../src/store.ts";

const secrets = { livekitKey: "APItest", livekitSecret: "s".repeat(64) };
const store = new Store(":memory:");
const app = createApp(store, secrets, "ws://192.168.1.2:7880");
let port = 0;

before(async () => {
  app.listen(0, "127.0.0.1");
  await once(app, "listening");
  port = (app.address() as AddressInfo).port;
});
const phones: WebSocket[] = [];
after(() => {
  for (const phone of phones) phone.terminate();
  app.close();
});

function crewWithTeam() {
  const [sam, asha] = [store.addCrew("Sam"), store.addCrew("asha")];
  const team = store.createTeam(sam.id, "Stage", "");
  store.addMember(asha.id, team.id);
  return { sam, asha, team };
}

/** A phone on shift. `sees` waits until its crew list reads as expected. */
function goOnShift(crew: { id: string; secret: string }, options = {}, at = port) {
  const socket = new WebSocket(`ws://127.0.0.1:${at}/live`, {
    headers: { authorization: `Bearer ${crew.id}.${crew.secret}` },
    ...options,
  });
  phones.push(socket);
  let latest = "";
  socket.on("message", (data) => {
    const message = JSON.parse(String(data));
    if (message.type !== "crew") return;
    latest = message.crew.map((c: any) => `${c.name} ${c.status}`).join(", ");
    socket.emit("list");
  });
  const sees = async (expected: string) => {
    const signal = AbortSignal.timeout(3000);
    while (latest !== expected) {
      await once(socket, "list", { signal }).catch(() => assert.equal(latest, expected));
    }
  };
  return { socket, sees };
}

test("shows who is on shift, off shift and out of range", async () => {
  const { sam, asha } = crewWithTeam();
  const samPhone = goOnShift(sam);
  await samPhone.sees("asha off, Sam on");
  const ashaPhone = goOnShift(asha);
  await samPhone.sees("asha on, Sam on");
  ashaPhone.socket.terminate();
  await samPhone.sees("asha away, Sam on");
  const back = goOnShift(asha);
  await samPhone.sees("asha on, Sam on");
  back.socket.close(OFF_SHIFT);
  await samPhone.sees("asha off, Sam on");
});

test("a phone that reconnects replaces its old connection and stays on shift", async () => {
  const { sam, asha } = crewWithTeam();
  const samPhone = goOnShift(sam);
  const first = goOnShift(asha);
  await samPhone.sees("asha on, Sam on");
  const second = goOnShift(asha);
  await once(first.socket, "close");
  await second.sees("asha on, Sam on");
  await samPhone.sees("asha on, Sam on");
});

test("everyone in the group sees who is ringing or declined, and outsiders can't interfere", async () => {
  const { sam, asha, team } = crewWithTeam();
  const lena = store.addCrew("Lena");
  store.addMember(lena.id, team.id);
  const id = crypto.randomUUID();
  store.createGroup(id, team.id, sam.id, "Sound", [asha.id]);
  const chat = `group:${id}`;
  const calls = new Calls(store, {
    rooms: async () => new Map([[chat, { startedAt: Date.now(), people: [sam.id] }]]),
    remove: async () => {},
  });
  await calls.refresh();
  const server = createServer();
  startLive(server, store, calls);
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  const at = (server.address() as AddressInfo).port;
  const samPhone = goOnShift(sam, {}, at);
  const seen: string[] = [];
  samPhone.socket.on("message", (data) => {
    const message = JSON.parse(String(data));
    if (message.type === "calls") seen.push(JSON.stringify(message.calls[0].statuses));
  });
  const [ashaPhone, lenaPhone] = [goOnShift(asha, {}, at), goOnShift(lena, {}, at)];
  for (const phone of [samPhone, ashaPhone, lenaPhone]) await phone.sees("asha on, Lena on, Sam on");
  const say = (phone: WebSocket, state: string) => phone.send(JSON.stringify({ type: "group-call", chat, state }));
  say(lenaPhone.socket, "declined");
  await new Promise((resolve) => setTimeout(resolve, 100));
  say(ashaPhone.socket, "ringing");
  say(ashaPhone.socket, "declined");
  while (seen.length < 3) await once(samPhone.socket, "message", { signal: AbortSignal.timeout(3000) });
  assert.deepEqual(seen, ["{}", JSON.stringify({ [asha.id]: "ringing" }), JSON.stringify({ [asha.id]: "declined" })]);
  server.close();
});

test("notices a phone that goes silent", async () => {
  const { sam, asha } = crewWithTeam();
  const server = createServer();
  startLive(server, store, new Calls(store, undefined), 40);
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  const at = (server.address() as AddressInfo).port;
  const samPhone = goOnShift(sam, {}, at);
  goOnShift(asha, { autoPong: false }, at); // Still connected, but never answers.
  await samPhone.sees("asha on, Sam on");
  await samPhone.sees("asha away, Sam on");
  assert.equal(samPhone.socket.readyState, WebSocket.OPEN);
  server.close();
});

test("refuses strangers, phones without a team, and never mixes teams", async () => {
  const refused = async (crew: { id: string; secret: string }) => {
    const { socket } = goOnShift(crew);
    socket.on("error", () => {});
    const [, res] = await once(socket, "unexpected-response");
    return res.statusCode;
  };
  assert.equal(await refused({ id: "nobody", secret: "x" }), 401);
  assert.equal(await refused(store.addCrew("Jo")), 403);

  const one = crewWithTeam();
  const other = store.addCrew("Zed");
  store.createTeam(other.id, "Other", "");
  const zed = goOnShift(other);
  await zed.sees("Zed on");
  const sam = goOnShift(one.sam);
  await sam.sees("asha off, Sam on");
});

test("new and renamed crew appear, and an off-shift phone can read the list", async () => {
  const { sam, team } = crewWithTeam();
  const samPhone = goOnShift(sam);
  await samPhone.sees("asha off, Sam on");
  const lena = store.addCrew("Lena");
  const headers = { authorization: `Bearer ${lena.id}.${lena.secret}` };
  const url = `http://127.0.0.1:${port}`;
  await fetch(`${url}/teams/join`, { method: "POST", headers, body: JSON.stringify({ token: team.token }) });
  await samPhone.sees("asha off, Lena off, Sam on");
  await fetch(`${url}/me`, { method: "PATCH", headers, body: JSON.stringify({ name: "Lena K" }) });
  await samPhone.sees("asha off, Lena K off, Sam on");
  const { crew } = (await (await fetch(`${url}/team/crew`, { headers })).json()) as any;
  assert.deepEqual(crew.map((c: any) => c.status), ["off", "off", "on"]);
});
