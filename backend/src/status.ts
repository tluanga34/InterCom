import type { IncomingMessage, ServerResponse } from "node:http";
import type { Status } from "./live.ts";

/** What a phone last said about itself. Kept in memory only. */
export interface Phone {
  version: string;
  /** Percent, or null if the phone doesn't know. */
  battery: number | null;
  charging: boolean;
  heardAt: number;
}
export interface StatusReport {
  voice: string;
  groupCalls: number;
  /** The version that phones can download. */
  latest: string | null;
  teams: { name: string; crew: { name: string; status: Status; phone: Phone | undefined }[] }[];
}

const LOW = 20;
const LABELS = { on: ["On shift", "good"], away: ["Out of range", "bad"], off: ["Off shift", "dim"] } as const;

const safe = (text: string) => text.replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);

export function duration(ms: number): string {
  const minutes = Math.floor(ms / 60_000);
  if (minutes < 1) return "less than a minute";
  return minutes < 60 ? `${minutes} min` : `${Math.floor(minutes / 60)} h ${minutes % 60} min`;
}

function row({ name, status, phone }: StatusReport["teams"][number]["crew"][number], latest: string | null): string {
  const [label, colour] = LABELS[status];
  const old = phone && latest && phone.version !== latest;
  const low = phone?.battery != null && phone.battery <= LOW && !phone.charging;
  const battery = phone?.battery == null ? "" : `${phone.battery}%${phone.charging ? ", charging" : low ? ", low" : ""}`;
  const heard = status === "on" ? "Now" : phone ? `${duration(Date.now() - phone.heardAt)} ago` : "";
  return `<tr><td class="name">${safe(name)}<td class="${colour}">${label}
<td${old ? ' class="bad"' : ""}>${phone ? safe(phone.version) + (old ? ", needs an update" : "") : ""}
<td${low ? ' class="bad"' : ""}>${battery}<td class="dim">${heard}`;
}

function page(address: string, report: StatusReport): string {
  const crew = report.teams.flatMap((team) => team.crew);
  const box = (label: string, value: string) => `<div class="box"><span class="dim">${label}</span><b>${safe(value)}</b></div>`;
  const teams = report.teams.map(
    (team) => `<h2>${safe(team.name)}</h2><table><tr><th>Name<th>Status<th>App version<th>Battery<th>Last heard from
${team.crew.map((person) => row(person, report.latest)).join("\n")}</table>`,
  );
  return `<!DOCTYPE html><html lang="en"><meta charset="utf-8"><meta http-equiv="refresh" content="5">
<title>InterComm server</title><style>
body{margin:0;padding:40px 48px;background:#121416;color:#F4F2ED;font:16px/1.4 Barlow,system-ui,sans-serif}
main{max-width:1004px;margin:auto}h1{font-size:40px;line-height:1.05;margin:0}h2{font-size:26px;margin:24px 0 0}
.dim{color:#B0B5BA}.good{color:#7EDB94}.bad{color:#FFB4A8}.boxes{display:flex;gap:14px;margin-top:18px}
.box{flex:1;padding:14px 18px;border-radius:16px;background:#1E2225}.box span{display:block;font-size:15px}.box b{font-size:26px}
table{width:100%;border-collapse:collapse;text-align:left}th,td{padding:12px 16px 12px 0;border-bottom:1px solid #2B3034}
th{padding:8px 16px 8px 0;font-size:15px;color:#B0B5BA}.name{font-size:20px;font-weight:700}</style>
<main><h1>InterComm server</h1><div class="dim">${safe(address)}, running for ${duration(process.uptime() * 1000)}</div>
<div class="boxes">${box("Phones on shift", `${crew.filter((c) => c.status === "on").length} of ${crew.length}`)}
${box("Voice server", report.voice)}${box("Group calls", String(report.groupCalls))}${box("App version", report.latest ?? "None")}</div>
${teams.join("") || '<p class="dim">No teams yet.</p>'}</main></html>`;
}

/** Only for a browser on the laptop itself, because it shows everyone's names. Returns false for any other address. */
export function serveStatus(req: IncomingMessage, res: ServerResponse, report: () => StatusReport): boolean {
  if (req.method !== "GET" || req.url !== "/status") return false;
  const { localAddress, remoteAddress, localPort } = req.socket;
  const headers = { "content-type": "text/html; charset=utf-8", "cache-control": "no-store" };
  // Also checks the address in the browser, so that another website can't read it.
  if (remoteAddress !== localAddress || req.headers.host !== `${localAddress}:${localPort}`) {
    res.writeHead(403, headers).end("Open this page on the laptop that runs the InterComm server.");
  } else {
    res.writeHead(200, headers).end(page(req.headers.host, report()));
  }
  return true;
}
