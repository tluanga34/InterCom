import { spawn } from "node:child_process";
import { existsSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { chooseLanIp, lanAddresses, livekitConfig, loadSecrets, type Secrets } from "./config.ts";

const root = join(import.meta.dirname, "..");
export const dataDir = process.env.DATA_DIR ?? join(root, "data");
const bin = process.env.LIVEKIT_BIN ?? join(root, "bin", process.platform === "win32" ? "livekit-server.exe" : "livekit-server");

export function fail(message: string): never {
  console.error(message);
  process.exit(1);
}

export function loadSetup(): { lanIp: string; secrets: Secrets } {
  try {
    return { lanIp: chooseLanIp(process.env.LAN_IP, lanAddresses()), secrets: loadSecrets(dataDir) };
  } catch (err) {
    fail((err as Error).message);
  }
}

/** Runs LiveKit for as long as this process lives. If LiveKit stops, so does this process. */
export function startLiveKit(lanIp: string, secrets: Secrets): void {
  if (!existsSync(bin)) fail(`LiveKit not found at ${bin}. Run "npm run setup" while online.`);
  const configPath = join(dataDir, "livekit.yaml");
  writeFileSync(configPath, livekitConfig(lanIp, secrets), { mode: 0o600 });

  const livekit = spawn(bin, ["--config", configPath], { stdio: "inherit", windowsHide: true });
  livekit.on("error", (err) => fail(`Could not start LiveKit: ${err.message}`));
  livekit.on("exit", (code) => fail(`LiveKit stopped (exit code ${code}).`));
  process.on("exit", () => livekit.kill());
  for (const signal of ["SIGINT", "SIGTERM"] as const) process.on(signal, () => process.exit(0));
}
