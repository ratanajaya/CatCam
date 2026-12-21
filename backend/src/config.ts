import { relayConfig } from "./ice.ts";

// Validate deployment inputs before initializing Firebase or opening a listener.
export function productionConfig(env: NodeJS.ProcessEnv) {
  if (["FIREBASE_AUTH_EMULATOR_HOST", "FIREBASE_DATABASE_EMULATOR_HOST"].some(key => env[key] !== undefined)) {
    throw new Error("Remove emulator settings from the hosted service");
  }
  const projectId = env.GCLOUD_PROJECT;
  const databaseURL = env.CATCAM_DATABASE_URL;
  if (!projectId || !/^[a-z][a-z0-9-]{4,28}[a-z0-9]$/.test(projectId) || projectId.startsWith("demo-")) {
    throw new Error("Provide a hosted GCLOUD_PROJECT");
  }
  if (!databaseURL || !/^https:\/\/[a-z0-9-]+\.(?:firebaseio\.com|(?:[a-z0-9-]+\.)?firebasedatabase\.app)$/.test(databaseURL)) {
    throw new Error("Provide a Realtime Database HTTPS origin");
  }
  const port = env.PORT ?? "8080";
  if (!/^[0-9]+$/.test(port) || Number(port) < 1 || Number(port) > 65535) {
    throw new Error("Provide a valid listener port");
  }
  return { projectId, databaseURL, port: Number(port), host: env.HOST ?? "0.0.0.0", relay: relayConfig(env) };
}
