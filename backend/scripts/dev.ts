// Development only: restarts the backend when a file in src/ changes, and leaves LiveKit running.
// Not "node --watch", because on Windows that can leave an old LiveKit behind holding its ports.
import { spawn, type ChildProcess } from "node:child_process";
import { watch } from "node:fs";
import { join } from "node:path";
import { loadSetup, startLiveKit } from "../src/setup.ts";

const src = join(import.meta.dirname, "..", "src");
const { lanIp, secrets } = loadSetup();
startLiveKit(lanIp, secrets);

let backend: ChildProcess | undefined;
let restarting = false;

function start(): void {
  restarting = false;
  const child = spawn(process.execPath, [join(src, "main.ts")], {
    stdio: "inherit",
    env: { ...process.env, LAN_IP: lanIp, LIVEKIT_EXTERNAL: "1" },
  });
  backend = child;
  child.on("exit", () => {
    backend = undefined;
    if (restarting) start();
    else console.log("Backend stopped. Save a file in src/ to start it again.");
  });
}

function restart(): void {
  console.log("Change found, restarting the backend.");
  if (!backend) return start();
  restarting = true;
  backend.kill();
}

let timer: NodeJS.Timeout | undefined;
watch(src, { recursive: true }, () => {
  clearTimeout(timer); // Editors often write a file in several steps.
  timer = setTimeout(restart, 200);
});
process.on("exit", () => backend?.kill());
start();
