import { createReadStream, existsSync, readFileSync, statSync } from "node:fs";
import type { IncomingMessage, ServerResponse } from "node:http";
import { join } from "node:path";
import { pipeline } from "node:stream";

/** The app that phones can download, put here by "gradlew publishApp". */
export interface Release {
  code: number;
  name: string;
  size: number;
}

function find(dir: string): (Release & { path: string }) | null {
  const details = join(dir, "output-metadata.json");
  if (!existsSync(details)) return null;
  try {
    const [apk] = JSON.parse(readFileSync(details, "utf8")).elements;
    const path = join(dir, apk.outputFile);
    return { code: apk.versionCode, name: apk.versionName, size: statSync(path).size, path };
  } catch {
    return null; // Being replaced right now.
  }
}

export function currentRelease(dir: string): Release | null {
  const release = find(dir);
  return release && { code: release.code, name: release.name, size: release.size };
}

const page = (body: string) => `<!DOCTYPE html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1"><title>InterComm</title>
<style>body{margin:0;padding:48px 24px;background:#121416;color:#F4F2ED;font:18px/1.5 system-ui,sans-serif}
main{max-width:420px;margin:auto}h1{font-size:40px;margin:0 0 8px}a{display:block;margin:28px 0;padding:18px;
border-radius:16px;background:#F4F2ED;color:#121416;font-size:22px;font-weight:700;text-align:center;text-decoration:none}
li{margin:8px 0}p,li{color:#B0B5BA}</style><main><h1>InterComm</h1>${body}</main></html>`;

/** The page for a phone without the app, and the app itself. Returns false for any other address. */
export function serveDownload(req: IncomingMessage, res: ServerResponse, dir: string): boolean {
  if (req.method !== "GET" || (req.url !== "/" && req.url !== "/intercomm.apk")) return false;
  const release = find(dir);
  if (req.url === "/") {
    const body = release
      ? `<p>Version ${release.name.replace(/[^\w. -]/g, "")}, ${Math.round(release.size / 1e6)} MB, for 64-bit phones with Android 8 or newer.</p>
<a href="/intercomm.apk">Download</a><ol><li>Open the downloaded file.</li><li>If Android asks, allow this browser to
install apps.</li><li>Open InterComm and scan your team's QR code.</li></ol>`
      : "<p>The app isn't on this server yet. Ask whoever runs it.</p>";
    res.writeHead(200, { "content-type": "text/html; charset=utf-8", "cache-control": "no-store" }).end(page(body));
  } else if (release) {
    res.writeHead(200, {
      "content-type": "application/vnd.android.package-archive",
      "content-length": release.size,
      "content-disposition": 'attachment; filename="intercomm.apk"',
      "cache-control": "no-store",
    });
    pipeline(createReadStream(release.path), res, () => {}); // A phone may walk away halfway.
  } else {
    res.writeHead(404).end();
  }
  return true;
}
