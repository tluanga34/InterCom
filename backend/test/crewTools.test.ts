import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { request } from "node:http";
import type { AddressInfo } from "node:net";
import { after, before, test } from "node:test";
import { WebSocket } from "ws";
import { createApp } from "../src/app.ts";
import { OFF_SHIFT } from "../src/live.ts";
import { Store } from "../src/store.ts";

const store = new Store(":memory:");
const app = createApp(store, { livekitKey: "APItest", livekitSecret: "s".repeat(64) }, "ws://192.168.1.2:7880");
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

/** A phone on shift. `until` waits for a message of this type for which `ready` is true. */
async function goOnShift(crew: { id: string; secret: string }) {
  const socket = new WebSocket(`ws://127.0.0.1:${port}/live`, {
    headers: { authorization: `Bearer ${crew.id}.${crew.secret}` },
  });
  phones.push(socket);
  const seen: any[] = [];
  socket.on("message", (data) => {
    seen.push(JSON.parse(String(data)));
    socket.emit("news");
  });
  const until = async (type: string, ready: (message: any) => boolean = () => true) => {
    const signal = AbortSignal.timeout(3000);
    for (;;) {
      const found = seen.findIndex((m) => m.type === type && ready(m));
      if (found >= 0) return seen.splice(0, found + 1).at(-1);
      await once(socket, "news", { signal }).catch(() => assert.fail(`No such "${type}" message`));
    }
  };
  const say = (message: object) => socket.send(JSON.stringify(message));
  const marks = await until("marks");
  await until("alerts");
  say({ type: "sync", after: 0 });
  await until("messages");
  return { socket, seen, until, say, marks };
}

function crewOf3() {
  const [sam, asha, ravi] = [store.addCrew("Sam"), store.addCrew("Asha"), store.addCrew("Ravi")];
  const team = store.createTeam(sam.id, "Stage <1>", "");
  store.addMember(asha.id, team.id);
  store.addMember(ravi.id, team.id);
  return { sam, asha, ravi, team };
}

test("an alert reaches everyone, also those who come on shift later, with who is on it", async () => {
  const { sam, asha, ravi } = crewOf3();
  const [samPhone, ashaPhone] = [await goOnShift(sam), await goOnShift(asha)];
  const id = randomUUID();
  ashaPhone.say({ type: "alert", id, text: " Medical at Gate 2 " });
  ashaPhone.say({ type: "alert", id, text: "Medical at Gate 2" }); // Sent again after a lost connection.
  const { alerts } = await samPhone.until("alerts", (m) => m.alerts.length > 0);
  assert.deepEqual(alerts, [{ id, sender: asha.id, text: "Medical at Gate 2", replies: {}, seconds: 0 }]);
  samPhone.say({ type: "alert-reply", id, state: "on-it" });
  samPhone.say({ type: "alert-reply", id, state: "seen" }); // Doesn't take it back.
  samPhone.say({ type: "alert-reply", id, state: "nonsense" });
  await ashaPhone.until("alerts", (m) => m.alerts[0]?.replies[sam.id] === "on-it");

  const raviPhone = await goOnShift(ravi);
  raviPhone.say({ type: "alert-reply", id, state: "seen" });
  const news = await ashaPhone.until("alerts", (m) => m.alerts[0]?.replies[ravi.id]);
  assert.deepEqual(news.alerts[0].replies, { [sam.id]: "on-it", [ravi.id]: "seen" });

  raviPhone.say({ type: "alert-end", id }); // Neither its sender nor an owner.
  raviPhone.say({ type: "alert", id: randomUUID(), text: "" });
  const second = randomUUID();
  raviPhone.say({ type: "alert", id: second, text: "Fire" });
  const both = await samPhone.until("alerts", (m) => m.alerts.some((a: any) => a.id === second));
  assert.deepEqual(both.alerts.map((a: any) => a.text), ["Fire", "Medical at Gate 2"]);
  samPhone.say({ type: "alert-end", id: second }); // The team's owner.
  ashaPhone.say({ type: "alert-end", id });
  await raviPhone.until("alerts", (m) => m.alerts.length === 0);
});

test("alerts stay in their own team and go with it", async () => {
  const one = crewOf3();
  const two = crewOf3();
  const [sam, other] = [await goOnShift(one.sam), await goOnShift(two.sam)];
  const id = randomUUID();
  sam.say({ type: "alert", id, text: "Fire" });
  await sam.until("alerts", (m) => m.alerts.length === 1);
  other.say({ type: "alert-reply", id, state: "on-it" });
  other.say({ type: "alert-end", id });
  other.say({ type: "test-call", id: randomUUID(), seconds: 0 });
  await other.until("test-ring"); // By now the others have been handled.
  assert.deepEqual(store.alertsIn(one.team.id).map((a) => a.replies), [{}]);
  assert.equal(store.alertsIn(two.team.id).length, 0);
  store.deleteTeam(one.team.id);
  assert.equal(store.alertsIn(one.team.id).length, 0);
});

test("the sender learns who has got and read a message", async () => {
  const { sam, asha, ravi, team } = crewOf3();
  store.createGroup("group-marks-000001", team.id, sam.id, "Sound", [asha.id]);
  const [samPhone, ashaPhone] = [await goOnShift(sam), await goOnShift(asha)];
  samPhone.say({ type: "send", id: randomUUID(), chat: "group:group-marks-000001", text: "Hello" });
  const { messages } = await ashaPhone.until("messages", (m) => m.messages.length > 0);
  const { seq } = messages[0];
  ashaPhone.say({ type: "got", seq: 0 });
  ashaPhone.say({ type: "got", seq });
  assert.equal((await samPhone.until("got", (m) => m.crew === asha.id)).seq, seq);
  ashaPhone.say({ type: "read", chat: "group:group-marks-000001", seq: seq + 1000 }); // Never more than there is.
  ashaPhone.say({ type: "read", chat: "crew:" + ravi.id, seq });
  assert.deepEqual(await samPhone.until("read"), { type: "read", chat: "group:group-marks-000001", crew: asha.id, seq });

  // Someone added later could never see it, and a phone that comes back is told everything.
  store.addToGroup("group-marks-000001", [ravi.id]);
  samPhone.socket.close(OFF_SHIFT);
  const { marks } = await goOnShift(sam);
  assert.equal(marks.got[asha.id], seq);
  assert.deepEqual(marks.reads, [{ chat: "group:group-marks-000001", crew: asha.id, seq }]);
  assert.equal(marks.joined.find((m: any) => m.crew === ravi.id).seq, seq);
  assert.ok(marks.joined.find((m: any) => m.crew === asha.id).seq < seq);
});

test("private chats are read by name, and nobody can read someone else's", async () => {
  const { sam, asha, ravi } = crewOf3();
  const [samPhone, ashaPhone, raviPhone] = [await goOnShift(sam), await goOnShift(asha), await goOnShift(ravi)];
  samPhone.say({ type: "send", id: randomUUID(), chat: `crew:${asha.id}`, text: "Hi" });
  const { messages } = await ashaPhone.until("messages", (m) => m.messages.length > 0);
  ashaPhone.say({ type: "read", chat: messages[0].chat, seq: messages[0].seq });
  const read = await samPhone.until("read");
  assert.deepEqual([read.chat, read.crew], [`crew:${asha.id}`, asha.id]);
  raviPhone.say({ type: "test-call", id: randomUUID(), seconds: 0 });
  await raviPhone.until("test-ring");
  assert.ok(!raviPhone.seen.some((m) => m.type === "read"));
});

test("a test call rings later, unless it's cancelled", async () => {
  const { sam } = crewOf3();
  const phone = await goOnShift(sam);
  const [first, second] = [randomUUID(), randomUUID()];
  phone.say({ type: "test-call", id: first, seconds: 0.1 });
  phone.say({ type: "test-cancel" });
  phone.say({ type: "test-call", id: randomUUID(), seconds: 1e9 });
  phone.say({ type: "test-call", id: second, seconds: 0.3 });
  assert.equal((await phone.until("test-ring")).id, second);
});

function get(path: string, headers = {}): Promise<{ status: number; body: string }> {
  return new Promise((resolve, reject) => {
    request({ host: "127.0.0.1", port, path, headers }, async (res) => {
      let body = "";
      for await (const chunk of res) body += chunk;
      resolve({ status: res.statusCode!, body });
    }).on("error", reject).end();
  });
}

test("the status page shows each phone, and only to the laptop itself", async () => {
  const { sam } = crewOf3();
  const phone = await goOnShift(sam);
  phone.say({ type: "phone", version: "0.1<b>", battery: 16, charging: false });
  phone.say({ type: "test-call", id: randomUUID(), seconds: 0 });
  await phone.until("test-ring");
  const { status, body } = await get("/status");
  assert.equal(status, 200);
  assert.match(body, /16%, low/);
  assert.match(body, /Stage &#60;1&#62;/);
  assert.ok(!body.includes("0.1<b>"));
  assert.ok(!body.includes(sam.secret));
  assert.equal((await get("/status", { host: "example.com" })).status, 403);
});
