// For pm2, which "npm start" uses. It runs InterComm in the background and starts it again whenever it stops.
module.exports = {
  apps: [
    {
      name: "intercomm",
      cwd: __dirname,
      script: "src/main.ts",
      interpreter: "node", // pm2 would otherwise use Bun for TypeScript.
      restart_delay: 5_000,
      max_restarts: 1_000_000, // Never give up, such as while the laptop waits for the crew Wi-Fi.
      time: true, // Dates in the log.
      env: { INTERCOMM_RESTARTS: "1" }, // Stops when the laptop's address changes, so that pm2 starts it on the new one.
    },
  ],
};
