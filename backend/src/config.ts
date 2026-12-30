import { randomBytes } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { networkInterfaces } from "node:os";
import { join } from "node:path";

export interface Secrets {
  livekitKey: string;
  livekitSecret: string;
}

/** Loads the secrets, creating them on first run. */
export function loadSecrets(dataDir: string): Secrets {
  const path = join(dataDir, "secrets.json");
  if (existsSync(path)) return JSON.parse(readFileSync(path, "utf8")) as Secrets;
  mkdirSync(dataDir, { recursive: true });
  const secrets: Secrets = {
    livekitKey: "API" + randomBytes(8).toString("hex"),
    livekitSecret: randomBytes(32).toString("hex"),
  };
  writeFileSync(path, JSON.stringify(secrets, null, 2), { mode: 0o600 });
  return secrets;
}

export function lanAddresses(): { name: string; address: string }[] {
  return Object.entries(networkInterfaces()).flatMap(([name, addrs]) =>
    (addrs ?? [])
      .filter((a) => a.family === "IPv4" && !a.internal && !a.address.startsWith("169.254."))
      .map((a) => ({ name, address: a.address })),
  );
}

/** LAN_IP wins. Otherwise use the only adapter, and refuse to guess between several. */
export function chooseLanIp(override: string | undefined, candidates: { name: string; address: string }[]): string {
  if (override) return override;
  const real = candidates.filter((c) => !/vEthernet|WSL|Docker|VirtualBox|VMware|Tailscale|VPN|^(br-|veth|virbr|vmnet|vboxnet|tun|wg)/i.test(c.name));
  if (real.length === 1) return real[0]!.address;
  const list = candidates.map((c) => `  ${c.address}  (${c.name})`).join("\n") || "  none found";
  throw new Error(`Can't tell which network the phones use. Set LAN_IP to one of:\n${list}`);
}

/** JSON is valid YAML, so LiveKit can read this directly. */
export function livekitConfig(lanIp: string, s: Secrets): string {
  return JSON.stringify(
    {
      port: 7880,
      logging: { level: "warn" }, // Otherwise it logs each of our requests, one every second.
      bind_addresses: [lanIp],
      rtc: {
        tcp_port: 7881,
        udp_port: 7882,
        use_external_ip: false,
        node_ip: lanIp,
        // Otherwise it also uses adapters the phones cannot reach, such as WSL, but gives them all lanIp.
        ips: { includes: [`${lanIp}/32`] },
      },
      keys: { [s.livekitKey]: s.livekitSecret },
      room: { auto_create: true, max_participants: 25 },
    },
    null,
    2,
  );
}
