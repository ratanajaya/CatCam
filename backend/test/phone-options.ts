import assert from "node:assert/strict";

export async function phoneProbeArgs(options: {
  hosted: boolean, relayTest: boolean, media: boolean,
  fixturePort: number, apiPort: number, mediaPort?: number,
}, reverse: (port: number) => Promise<string>) {
  assert(!options.relayTest || (options.hosted && options.media), "Relay checks require hosted media");
  const args = ["-e", "fixture", await reverse(options.fixturePort)];
  if (options.hosted) args.push("-e", "hosted", "true");
  if (options.relayTest) args.push("-e", "relay", "true");
  if (!options.hosted) args.push("-e", "api", await reverse(options.apiPort), "-e", "auth", await reverse(9099));
  if (options.media) {
    if (options.mediaPort) await reverse(options.mediaPort);
    args.push("-e", "media", "true");
  }
  return args;
}
