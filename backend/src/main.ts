import { join } from "node:path";
import { createApp } from "./app.ts";
import { startBackups } from "./backups.ts";
import { liveKitMedia } from "./calls.ts";
import { lanAddresses } from "./config.ts";
import { startDiscovery } from "./discovery.ts";
import { startKeepAwake } from "./keepAwake.ts";
import { dataDir, fail, loadSetup, startLiveKit } from "./setup.ts";
import { Store } from "./store.ts";

const port = Number(process.env.PORT ?? 8080);
const { lanIp, secrets } = loadSetup();

// "npm run dev" runs LiveKit itself, so that calls survive a backend restart.
if (process.env.LIVEKIT_EXTERNAL !== "1") startLiveKit(lanIp, secrets);

const address = `${lanIp}:${port}`;
const store = new Store(join(dataDir, "intercomm.db"));
const media = liveKitMedia(`http://${lanIp}:7880`, secrets);
const app = createApp(store, secrets, `ws://${lanIp}:7880`, media, join(import.meta.dirname, "..", "app"));
app
  .on("error", (err) => fail(`Backend error: ${err.message}`))
  .listen(port, lanIp, () => {
    startDiscovery(address);
    startBackups(store, process.env.BACKUP_DIR ?? join(dataDir, "backups"));
    startKeepAwake(() => app.anyoneOnShift());
    console.log(`\nServer address: ${address}\nPhones can download the app from http://${address}\nSee who is connected at http://${address}/status (on this laptop only)\n`);
  });

// pm2 starts it again, on the laptop's new address.
if (process.env.INTERCOMM_RESTARTS) {
  let missing = 0;
  setInterval(() => {
    missing = lanAddresses().some((a) => a.address === lanIp) ? 0 : missing + 1;
    if (missing === 3) fail(`The laptop no longer has the address ${lanIp}.`);
  }, 5_000).unref();
}
