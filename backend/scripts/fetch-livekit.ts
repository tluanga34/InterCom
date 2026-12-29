// Downloads the pinned LiveKit server for Windows into bin/ and checks its hash.
// Needs internet once; the venue laptop runs offline afterwards.
import { createHash } from "node:crypto";
import { execFileSync } from "node:child_process";
import { mkdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";

const VERSION = "1.14.1";
if (process.platform !== "win32") {
  throw new Error("This script only supports Windows. Install livekit-server yourself and set LIVEKIT_BIN.");
}
const file = `livekit_${VERSION}_windows_${process.arch === "arm64" ? "arm64" : "amd64"}.zip`;
const base = `https://github.com/livekit/livekit/releases/download/v${VERSION}`;

async function download(name: string): Promise<Buffer> {
  const res = await fetch(`${base}/${name}`);
  if (!res.ok) throw new Error(`Download of ${name} failed: HTTP ${res.status}`);
  return Buffer.from(await res.arrayBuffer());
}

const [zip, checksums] = await Promise.all([download(file), download("checksums.txt")]);
const expected = checksums.toString().split("\n").map((l) => l.trim().split(/\s+/)).find((p) => p[1] === file)?.[0];
const actual = createHash("sha256").update(zip).digest("hex");
if (!expected || expected !== actual) throw new Error(`Checksum mismatch for ${file}`);

const bin = join(import.meta.dirname, "..", "bin");
mkdirSync(bin, { recursive: true });
const zipPath = join(bin, file);
writeFileSync(zipPath, zip);
// Windows ships bsdtar, which can unpack zip files.
execFileSync(join(process.env.SystemRoot ?? "C:\\Windows", "System32", "tar.exe"), ["-xf", zipPath, "-C", bin]);
console.log(`LiveKit ${VERSION} is ready in ${bin}`);
