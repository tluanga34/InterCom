import { join } from "node:path";
import { createApp } from "./app.ts";
import { startDiscovery } from "./discovery.ts";
import { dataDir, fail, loadSetup, startLiveKit } from "./setup.ts";
import { Store } from "./store.ts";

const port = Number(process.env.PORT ?? 8080);
const { lanIp, secrets } = loadSetup();

// "npm run dev" runs LiveKit itself, so that calls survive a backend restart.
if (process.env.LIVEKIT_EXTERNAL !== "1") startLiveKit(lanIp, secrets);

const address = `${lanIp}:${port}`;
const store = new Store(join(dataDir, "intercomm.db"));
createApp(store, secrets, `ws://${lanIp}:7880`)
  .on("error", (err) => fail(`Backend error: ${err.message}`))
  .listen(port, lanIp, () => {
    startDiscovery(address);
    console.log(`\nServer address: ${address}\nVoice test join code: ${secrets.joinSecret}\n`);
  });
