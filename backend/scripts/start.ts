// "npm start": runs the server in the background with pm2, on Windows and Ubuntu.
import { spawnSync } from "node:child_process";
import { join } from "node:path";

const { status } = spawnSync("pm2 start ecosystem.config.cjs", {
  cwd: join(import.meta.dirname, ".."),
  shell: true, // On Windows pm2 is a .cmd file.
  stdio: "inherit",
  env: { ...process.env, PM2_NO_INTERACTION: "true" }, // No connection to pm2's online monitoring service.
});
if (status) console.error('pm2 could not start the server. Is it installed? Run "npm install -g pm2" while online.');
process.exit(status ?? 1);
