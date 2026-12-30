// Downloads the pinned LiveKit server for Windows or Linux into bin/ and checks its hash.
// Needs internet once; the venue laptop runs offline afterwards.
import { createHash } from "node:crypto";
import { execFileSync } from "node:child_process";
import { mkdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";

const VERSION = "1.14.1";
const windows = process.platform === "win32";
if (!windows && process.platform !== "linux") {
  throw new Error("This script only supports Windows and Linux. Install livekit-server yourself and set LIVEKIT_BIN.");
}
const arch = process.arch === "arm64" ? "arm64" : "amd64";
const file = windows ? `livekit_${VERSION}_windows_${arch}.zip` : `livekit_${VERSION}_linux_${arch}.tar.gz`;
const base = `https://github.com/livekit/livekit/releases/download/v${VERSION}`;

async function download(name: string): Promise<Buffer> {
  const res = await fetch(`${base}/${name}`);
  if (!res.ok) throw new Error(`Download of ${name} failed: HTTP ${res.status}`);
  return Buffer.from(await res.arrayBuffer());
}

const [archive, checksums] = await Promise.all([download(file), download("checksums.txt")]);
const expected = checksums.toString().split("\n").map((l) => l.trim().split(/\s+/)).find((p) => p[1] === file)?.[0];
const actual = createHash("sha256").update(archive).digest("hex");
if (!expected || expected !== actual) throw new Error(`Checksum mismatch for ${file}`);

const bin = join(import.meta.dirname, "..", "bin");
mkdirSync(bin, { recursive: true });
const path = join(bin, file);
writeFileSync(path, archive);
// Windows ships bsdtar, which can unpack zip files.
const tar = windows ? join(process.env.SystemRoot ?? "C:\\Windows", "System32", "tar.exe") : "tar";
execFileSync(tar, ["-xf", path, "-C", bin]);
console.log(`LiveKit ${VERSION} is ready in ${bin}`);
