import { initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getDatabase } from "firebase-admin/database";
import { service } from "./service.ts";
import { productionConfig } from "./config.ts";

const config = productionConfig(process.env);
const app = initializeApp({ databaseURL: config.databaseURL, projectId: config.projectId });
export const server = service(getAuth(app), getDatabase(app), Date.now, config.relay)
  .listen(config.port, config.host);
