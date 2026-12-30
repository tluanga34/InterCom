import { spawn, type ChildProcess } from "node:child_process";

// Waits for its input to end, which also happens if this server is killed, so it can't be left behind.
const SCRIPT = `
$api = Add-Type -PassThru -Namespace InterComm -Name Power -MemberDefinition '[DllImport("kernel32.dll")] public static extern uint SetThreadExecutionState(uint flags);'
if ($api::SetThreadExecutionState([uint32]'0x80000001') -eq 0) { exit 1 }
[Console]::Out.WriteLine('awake')
[Console]::In.ReadLine() | Out-Null`;

export function holdAwake(): ChildProcess {
  const encoded = Buffer.from(SCRIPT, "utf16le").toString("base64");
  return spawn("powershell.exe", ["-NoProfile", "-NonInteractive", "-EncodedCommand", encoded], {
    stdio: ["pipe", "pipe", "ignore"],
    windowsHide: true,
  });
}

/** Stops Windows sleeping by itself while `needed`, and for half an hour after. The screen may still turn off. */
export function startKeepAwake(needed: () => boolean, quietMs = 30 * 60_000): void {
  if (process.platform !== "win32") return;
  let holder: ChildProcess | undefined;
  let until = Date.now() + quietMs; // Also after starting, while the crew arrives.
  const check = () => {
    if (needed()) until = Date.now() + quietMs;
    if (Date.now() < until && !holder) {
      const started = holdAwake();
      holder = started;
      started.on("error", (err) => console.error(`Can't keep the laptop awake: ${err.message}`));
      started.on("close", () => {
        if (holder === started) holder = undefined;
      });
    } else if (Date.now() >= until) {
      holder?.stdin?.end();
    }
  };
  check();
  setInterval(check, 15_000).unref();
}
