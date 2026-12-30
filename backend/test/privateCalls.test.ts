import assert from "node:assert/strict";
import { once } from "node:events";
import type { AddressInfo } from "node:net";
import { test } from "node:test";
import { WebSocket } from "ws";
import { createApp } from "../src/app.ts";
import { OFF_SHIFT } from "../src/live.ts";
import { PrivateCalls } from "../src/privateCalls.ts";
import { Store } from "../src/store.ts";

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

/** Asha, Ben and Cy, with short waits. `last` is the newest thing each phone was told. */
function setUp() {
  const on = new Set(["asha", "ben", "cy"]);
  const away = new Set<string>();
  const last: Record<string, any> = {};
  const hungUp: string[] = [];
  const calls = new PrivateCalls(
    {
      isOn: (id) => on.has(id),
      isAway: (id) => away.has(id),
      tell: (id, message) => on.has(id) && (last[id] = message),
      hangUp: (key) => hungUp.push(key),
    },
    40,
    40,
  );
  const leave = (id: string, offShift: boolean) => {
    on.delete(id);
    if (!offShift) away.add(id);
    calls.disconnected(id, offShift);
  };
  const back = (id: string) => {
    away.delete(id);
    on.add(id);
    calls.connected(id);
  };
  const reason = (id: string) => (last[id]?.call === null ? last[id].ended?.reason : "still in a call");
  return { calls, last, hungUp, leave, back, reason };
}
const AB = "pair:asha:ben";

test("rings, is answered and ends on both phones, whoever hangs up", () => {
  for (const who of ["asha", "ben"]) {
    const { calls, last, hungUp, reason } = setUp();
    calls.start("1", AB, "asha");
    assert.deepEqual(last.asha.call, { id: "1", chat: "crew:ben", incoming: false, answered: false });
    assert.deepEqual(last.ben.call, { id: "1", chat: "crew:asha", incoming: true, answered: false });
    assert.equal(calls.isAnswered(AB), false);
    calls.answer("1", "asha"); // Callers can't answer for the other person.
    assert.equal(calls.isAnswered(AB), false);
    calls.answer("1", "ben");
    assert.ok(last.asha.call.answered && last.ben.call.answered && calls.isAnswered(AB));
    calls.end("1", who);
    assert.deepEqual([reason("asha"), reason("ben")], ["ended", "ended"]);
    assert.deepEqual(hungUp, [AB]);
    assert.equal(calls.isAnswered(AB), false);
  }
});

test("declined, cancelled and not answered", async () => {
  const { calls, reason } = setUp();
  calls.start("1", AB, "asha");
  calls.end("1", "cy"); // Not Cy's call.
  assert.equal(reason("ben"), "still in a call");
  calls.end("1", "ben");
  assert.deepEqual([reason("asha"), reason("ben")], ["declined", "declined"]);
  calls.start("2", AB, "asha");
  calls.end("2", "asha");
  assert.deepEqual([reason("asha"), reason("ben")], ["cancelled", "cancelled"]);
  calls.start("3", AB, "asha");
  await sleep(80);
  assert.deepEqual([reason("asha"), reason("ben")], ["no-answer", "no-answer"]);
});

test("busy, off shift and out of range", () => {
  const { calls, last, leave, reason } = setUp();
  calls.start("1", AB, "asha");
  calls.start("2", "pair:ben:cy", "cy");
  assert.equal(reason("cy"), "busy");
  assert.equal(last.ben.call.id, "1", "Ben's phone keeps ringing for Asha");
  calls.end("1", "asha");
  leave("ben", true);
  calls.start("3", AB, "asha");
  assert.equal(reason("asha"), "off-shift");
  leave("cy", false);
  calls.start("4", "pair:asha:cy", "asha");
  assert.equal(reason("asha"), "out-of-range");
});

test("two people calling each other are connected", () => {
  const { calls, last } = setUp();
  calls.start("1", AB, "asha");
  calls.start("2", AB, "ben");
  assert.ok(last.asha.call.answered && last.ben.call.answered);
  assert.equal(last.ben.call.id, "1");
});

test("losing Wi-Fi: a short gap is fine, a long one ends the call", async () => {
  const { calls, last, leave, back, reason } = setUp();
  calls.start("1", AB, "asha");
  leave("ben", false);
  back("ben");
  assert.equal(last.ben.call.answered, false, "rings again");
  calls.answer("1", "ben");
  leave("ben", false);
  back("ben");
  await sleep(80);
  assert.equal(reason("asha"), "still in a call");
  leave("ben", false);
  await sleep(80);
  assert.equal(reason("asha"), "lost");
  back("ben");
  assert.equal(last.ben.call, null, "Ben's phone clears when it comes back");
});

test("both phones out of range: one returning doesn't keep the call for ever", async () => {
  const { calls, leave, back, reason } = setUp();
  calls.start("1", AB, "asha");
  calls.answer("1", "ben");
  leave("ben", false);
  leave("asha", false);
  back("asha");
  await sleep(80);
  assert.equal(reason("asha"), "lost");
});

test("going off shift, or a caller who disappears, ends it", () => {
  const { calls, leave, back, reason } = setUp();
  calls.start("1", AB, "asha");
  leave("ben", true);
  assert.equal(reason("asha"), "off-shift");
  back("ben");
  calls.start("2", AB, "asha");
  leave("asha", false);
  assert.equal(reason("ben"), "cancelled");
  back("asha");
  calls.start("3", AB, "asha");
  calls.answer("3", "ben");
  leave("ben", true);
  assert.equal(reason("asha"), "ended");
});

test("over the real connection, with a token only while the call is answered", async () => {
  const store = new Store(":memory:");
  const app = createApp(store, { livekitKey: "APItest", livekitSecret: "s".repeat(64) }, "ws://192.168.1.2:7880");
  app.listen(0, "127.0.0.1");
  await once(app, "listening");
  const at = `127.0.0.1:${(app.address() as AddressInfo).port}`;
  const [asha, ben, zed] = ["Asha", "Ben", "Zed"].map((name) => store.addCrew(name)) as [any, any, any];
  store.addMember(ben.id, store.createTeam(asha.id, "Stage", "").id);
  store.createTeam(zed.id, "Other", "");
  const auth = (c: any) => ({ authorization: `Bearer ${c.id}.${c.secret}` });
  const phone = async (crew: any) => {
    const socket = new WebSocket(`ws://${at}/live`, { headers: auth(crew) });
    let latest: any;
    socket.on("message", (data) => {
      const message = JSON.parse(String(data));
      if (message.type === "private") {
        latest = message;
        socket.emit("private");
      }
    });
    await once(socket, "open");
    const until = async (check: (m: any) => boolean) => {
      while (!latest || !check(latest)) await once(socket, "private", { signal: AbortSignal.timeout(3000) });
      return latest;
    };
    return { socket, until, say: (message: object) => socket.send(JSON.stringify(message)) };
  };
  const token = async (crew: any, chat: string) =>
    (await fetch(`http://${at}/calls`, { method: "POST", headers: auth(crew), body: JSON.stringify({ chat }) })).status;
  const [a, b, z] = [await phone(asha), await phone(ben), await phone(zed)];
  const id = "0123456789abcdef";

  z.say({ type: "call", id, chat: `crew:${asha.id}` });
  await z.until((m) => m.ended?.reason === "off-shift"); // Another team learns nothing about Asha.

  a.say({ type: "call", id, chat: `crew:${ben.id}` });
  await b.until((m) => m.call?.incoming);
  assert.equal(await token(asha, `crew:${ben.id}`), 403);
  b.say({ type: "answer", id });
  await a.until((m) => m.call?.answered);
  assert.equal(await token(asha, `crew:${ben.id}`), 200);
  assert.equal(await token(ben, `crew:${asha.id}`), 200);
  assert.equal(await token(zed, `crew:${asha.id}`), 403);
  b.socket.close(OFF_SHIFT);
  await a.until((m) => m.ended?.reason === "ended");
  assert.equal(await token(asha, `crew:${ben.id}`), 403);
  for (const { socket } of [a, z]) socket.terminate();
  app.close();
});
