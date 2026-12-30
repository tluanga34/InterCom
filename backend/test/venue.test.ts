import assert from "node:assert/strict";
import { once } from "node:events";
import { mkdirSync, mkdtempSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, test } from "node:test";
import { createApp } from "../src/app.ts";
import { backUp } from "../src/backups.ts";
import { holdAwake } from "../src/keepAwake.ts";
import { Store } from "../src/store.ts";

const dir = mkdtempSync(join(tmpdir(), "intercomm-"));
after(() => rmSync(dir, { recursive: true }));

test("backs up hourly, thins out old copies, and a copy can be used", () => {
  const store = new Store(join(dir, "live.db"));
  const sam = store.addCrew("Sam");
  const backups = join(dir, "backups");
  const start = Date.parse("2026-12-01T00:30:00Z");
  const hour = 3_600_000;
  backUp(store, backups, start);
  backUp(store, backups, start + hour / 2);
  assert.deepEqual(readdirSync(backups), ["intercomm-2026-12-01T00-30-00Z.db"], "not more than hourly");
  writeFileSync(join(backups, "mine.db"), "keep");
  for (let i = 1; i < 24 * 20; i += 3) backUp(store, backups, start + i * hour);
  const kept = readdirSync(backups).filter((f) => f !== "mine.db").sort();
  assert.ok(readdirSync(backups).includes("mine.db"), "leaves other files alone");
  assert.equal(new Set(kept.map((f) => f.slice(10, 20))).size, 14, "14 days");
  assert.equal(kept.length, 24 + 11, "the last 24, and one for each earlier day");
  const copy = new Store(join(backups, kept.at(-1)!));
  assert.equal(copy.findCrew(sam.id, sam.secret)?.name, "Sam");
  copy.close();
  store.close();
});

test("offers the app for download", async () => {
  const apps = join(dir, "app");
  mkdirSync(apps);
  const app = createApp(new Store(":memory:"), { livekitKey: "k", livekitSecret: "s".repeat(64) }, "ws://x", undefined, apps);
  app.listen(0, "127.0.0.1");
  await once(app, "listening");
  const base = `http://127.0.0.1:${(app.address() as AddressInfo).port}`;
  assert.deepEqual(await (await fetch(`${base}/app`)).json(), { release: null });
  assert.match(await (await fetch(base)).text(), /isn't on this server yet/);
  assert.equal((await fetch(`${base}/intercomm.apk`)).status, 404);

  const apk = Buffer.alloc(3_000_000, 7);
  writeFileSync(join(apps, "app-release.apk"), apk);
  const elements = [{ versionCode: 12, versionName: "1.2.0", outputFile: "app-release.apk" }];
  writeFileSync(join(apps, "output-metadata.json"), JSON.stringify({ elements }));
  assert.deepEqual(await (await fetch(`${base}/app`)).json(), { release: { code: 12, name: "1.2.0", size: apk.length } });
  assert.match(await (await fetch(base)).text(), /Version 1\.2\.0, 3 MB/);
  const got = await fetch(`${base}/intercomm.apk`);
  assert.ok(Buffer.from(await got.arrayBuffer()).equals(apk));
  assert.equal((await fetch(`${base}/output-metadata.json`)).status, 404);
  assert.equal(app.anyoneOnShift(), false);
  app.close();
});

test("keeps Windows awake until told to stop", { skip: process.platform !== "win32" }, async () => {
  const holder = holdAwake();
  const [said] = await once(holder.stdout!, "data", { signal: AbortSignal.timeout(20_000) });
  assert.match(String(said), /awake/);
  holder.stdin!.end();
  assert.deepEqual(await once(holder, "exit", { signal: AbortSignal.timeout(10_000) }), [0, null]);
});
