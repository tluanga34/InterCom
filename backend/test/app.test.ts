import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import { after, before, test } from "node:test";
import { createApp } from "../src/app.ts";
import { chooseLanIp, livekitConfig } from "../src/config.ts";
import { Store } from "../src/store.ts";

const secrets = { livekitKey: "APItest", livekitSecret: "s".repeat(64) };
const app = createApp(new Store(":memory:"), secrets, "ws://192.168.1.2:7880");
let base = "";

before(async () => {
  await new Promise<void>((r) => app.listen(0, "127.0.0.1", r));
  base = `http://127.0.0.1:${(app.address() as AddressInfo).port}`;
});
after(() => app.close());

const post = (body: string) => fetch(`${base}/crew`, { method: "POST", body });

test("rejects bad requests", async () => {
  assert.equal((await post(JSON.stringify({ name: "  " }))).status, 400);
  assert.equal((await post("{")).status, 400);
  assert.equal((await post("null")).status, 400);
  assert.equal((await post("x".repeat(5000))).status, 413);
  assert.equal((await fetch(`${base}/nothing`)).status, 404);
});

test("chooses the LAN address without guessing", () => {
  const wifi = { name: "Wi-Fi", address: "192.168.1.2" };
  const wsl = { name: "vEthernet (WSL)", address: "172.20.0.1" };
  assert.equal(chooseLanIp(undefined, [wifi, wsl]), "192.168.1.2");
  assert.equal(chooseLanIp("10.0.0.5", [wifi]), "10.0.0.5");
  assert.throws(() => chooseLanIp(undefined, [wifi, { name: "Ethernet", address: "10.0.0.2" }]), /LAN_IP/);
});

test("keeps LiveKit on the LAN address only", () => {
  const config = JSON.parse(livekitConfig("192.168.1.2", secrets));
  assert.deepEqual(config.bind_addresses, ["192.168.1.2"]);
  assert.deepEqual(config.rtc.ips.includes, ["192.168.1.2/32"]);
  assert.equal(config.rtc.use_external_ip, false);
});
