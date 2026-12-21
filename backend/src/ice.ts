import { createHmac, randomUUID } from "node:crypto";

export type Relay = { urls: string[], secret: string, force: boolean };

export function relayConfig(env: NodeJS.ProcessEnv): Relay | undefined {
  const secret = env.CATCAM_TURN_SECRET;
  const urls = env.CATCAM_TURN_URLS?.split(",");
  const force = env.CATCAM_FORCE_RELAY === "true";
  if (env.CATCAM_FORCE_RELAY !== undefined && !["true", "false"].includes(env.CATCAM_FORCE_RELAY)) {
    throw new Error("Invalid relay policy");
  }
  if (!urls && !secret && !force) return;
  if (!secret || !/^[0-9a-f]{64}$/.test(secret) || !urls?.length ||
      !urls.every(url => {
        const match = /^turns?:[A-Za-z0-9.-]+:([0-9]{1,5})(\?transport=(tcp|udp))?$/.exec(url);
        return match && Number(match[1]) > 0 && Number(match[1]) <= 65535;
      })) {
    throw new Error("Invalid TURN configuration");
  }
  return { secret, urls, force };
}

// coturn TURN REST API. Keep device and account IDs out of relay logs.
export function ice(relay: Relay | undefined, now: number) {
  if (!relay) return { iceServers: [], iceTransportPolicy: "all" };
  const expiry = Math.floor(now / 1000) + 3600;
  const username = expiry + ":" + randomUUID();
  const credential = createHmac("sha1", relay.secret).update(username).digest("base64");
  return {
    iceServers: [{ urls: relay.urls, username, credential }],
    iceTransportPolicy: relay.force ? "relay" : "all",
    expiresAtMs: expiry * 1000,
  };
}
