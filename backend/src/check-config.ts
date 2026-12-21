import { productionConfig } from "./config.ts";

try {
  const config = productionConfig(process.env);
  console.log("Hosted configuration valid; policy=" + (config.relay?.force ? "relay" : "all"));
} catch (error) {
  console.error(error instanceof Error ? error.message : "Invalid hosted configuration");
  process.exitCode = 1;
}
