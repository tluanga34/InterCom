import { mkdirSync, readdirSync, renameSync, rmSync } from "node:fs";
import { join } from "node:path";
import type { Store } from "./store.ts";

const HOUR = 3_600_000;
const NAME = /^intercomm-(\d{4}-\d\d-\d\d)T(\d\d)-(\d\d)-(\d\d)Z\.db$/;

/** Newest first. */
const list = (dir: string) => readdirSync(dir).filter((file) => NAME.test(file)).sort().reverse();
const timeOf = (file: string) => Date.parse(file.replace(NAME, "$1T$2:$3:$4Z"));

/** Copies the database if the newest copy is at least an hour old. Keeps the last 24, and one a day for 14 days. */
export function backUp(store: Store, dir: string, now = Date.now()): void {
  mkdirSync(dir, { recursive: true });
  const newest = list(dir)[0];
  if (newest && now - timeOf(newest) < HOUR && timeOf(newest) <= now) return;
  const name = `intercomm-${new Date(now).toISOString().slice(0, 19).replaceAll(":", "-")}Z.db`;
  const part = join(dir, "unfinished.tmp");
  rmSync(part, { force: true });
  store.copyTo(part);
  renameSync(part, join(dir, name)); // So that a power cut can't leave half a backup.

  const days = new Set<string>();
  list(dir).forEach((file, i) => {
    const day = file.replace(NAME, "$1");
    const firstOfDay = !days.has(day);
    days.add(day);
    if (i >= 24 && !(firstOfDay && days.size <= 14)) rmSync(join(dir, file));
  });
}

export function startBackups(store: Store, dir: string): void {
  let failing = false;
  const run = () => {
    try {
      backUp(store, dir);
      failing = false;
    } catch (err) {
      if (!failing) console.error(`BACKUP FAILED: ${(err as Error).message}`);
      failing = true;
    }
  };
  run();
  setInterval(run, 5 * 60_000).unref();
}
