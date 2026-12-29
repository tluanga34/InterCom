import assert from "node:assert/strict";
import { createSocket } from "node:dgram";
import { once } from "node:events";
import { mkdtempSync, rmSync } from "node:fs";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, before, test } from "node:test";
import { createApp } from "../src/app.ts";
import { DISCOVERY_QUESTION, startDiscovery } from "../src/discovery.ts";
import { Store } from "../src/store.ts";

const secrets = { livekitKey: "APItest", livekitSecret: "s".repeat(64), joinSecret: "abcd1234" };
const app = createApp(new Store(":memory:"), secrets, "ws://192.168.1.2:7880");
let base = "";

before(async () => {
  app.listen(0, "127.0.0.1");
  await once(app, "listening");
  base = `http://127.0.0.1:${(app.address() as AddressInfo).port}`;
});
after(() => app.close());

async function call(method: string, path: string, body?: unknown, login?: string) {
  const res = await fetch(base + path, {
    method,
    headers: login ? { authorization: `Bearer ${login}` } : {},
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  return { status: res.status, body: (await res.json()) as any };
}
async function signUp(name: string): Promise<string> {
  const { body } = await call("POST", "/crew", { name });
  return `${body.id}.${body.secret}`;
}

test("one phone creates a team and another joins with its token", async () => {
  const [sam, asha] = [await signUp("Sam"), await signUp("  Asha ")];
  const team = (await call("POST", "/teams", { name: "Riverside Stage", description: "Main crew" }, sam)).body;
  assert.match(team.token, /^[A-HJKMNP-Z2-9]{4}-[A-HJKMNP-Z2-9]{4}$/);

  const typed = team.token.toLowerCase().replace("-", " ");
  assert.deepEqual((await call("POST", "/teams/join", { token: typed }, asha)).body, team);
  assert.equal((await call("POST", "/teams/join", { token: team.token }, asha)).status, 200, "joining twice is fine");

  const me = (await call("GET", "/me", undefined, asha)).body;
  assert.equal(me.name, "Asha");
  assert.deepEqual(me.team, team);
});

test("checks what is typed", async () => {
  const jo = await signUp("Jo");
  assert.equal((await call("POST", "/crew", { name: " " })).status, 400);
  assert.equal((await call("POST", "/crew", { name: "x".repeat(41) })).status, 400);
  assert.equal((await call("POST", "/teams", { name: "" }, jo)).status, 400);
  assert.equal((await call("POST", "/teams", { name: "A", description: "x".repeat(201) }, jo)).status, 400);
  assert.equal((await call("POST", "/teams/join", { token: "AAAA-AAAA" }, jo)).status, 404);
  assert.equal((await call("POST", "/teams", { name: "No description" }, jo)).body.description, "");
  assert.equal((await call("POST", "/teams", { name: "Second" }, jo)).status, 409);
});

test("a phone can't act as someone else", async () => {
  const [mika, ravi] = [await signUp("Mika"), await signUp("Ravi")];
  const forged = `${mika.split(".")[0]}.${ravi.split(".")[1]}`;
  assert.equal((await call("GET", "/me", undefined, forged)).status, 401);
  assert.equal((await call("GET", "/me")).status, 401);
  assert.equal((await call("POST", "/teams", { name: "X" })).status, 401);
  assert.equal((await call("PATCH", "/me", { name: "Mika B" }, mika)).body.name, "Mika B");
  assert.equal((await call("GET", "/me", undefined, ravi)).body.name, "Ravi");
});

test("logins and teams survive a restart", () => {
  const dir = mkdtempSync(join(tmpdir(), "intercomm-"));
  try {
    let store = new Store(join(dir, "test.db"));
    const crew = store.addCrew("Dina");
    const team = store.createTeam(crew.id, "Night crew", "");
    store.close();
    store = new Store(join(dir, "test.db"));
    assert.equal(store.findCrew(crew.id, crew.secret)?.name, "Dina");
    assert.equal(store.findCrew(crew.id, "wrong"), null);
    assert.deepEqual(store.teamOf(crew.id), team);
    store.close();
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test("answers phones that look for the server", async () => {
  const server = startDiscovery("192.168.1.2:8080", 0);
  await once(server, "listening");
  const phone = createSocket("udp4");
  phone.send("something else", server.address().port, "127.0.0.1");
  phone.send(DISCOVERY_QUESTION, server.address().port, "127.0.0.1");
  const [answer] = await once(phone, "message");
  assert.deepEqual(JSON.parse(String(answer)), { app: "intercomm", address: "192.168.1.2:8080" });
  phone.close();
  server.close();
});
