import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { deleteApp, initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getDatabase } from "firebase-admin/database";
import { service } from "../src/service.ts";
import type { Relay } from "../src/ice.ts";

const authHost = "127.0.0.1:9099";
const dbHost = "127.0.0.1:9000";
const projectId = "demo-catcam";
const namespace = projectId + "-default-rtdb";
assert.equal(process.env.FIREBASE_AUTH_EMULATOR_HOST, authHost);
assert.equal(process.env.FIREBASE_DATABASE_EMULATOR_HOST, dbHost);
assert.equal(process.env.GCLOUD_PROJECT, projectId);

async function login(method: string, fields: object) {
  const url = `http://${authHost}/identitytoolkit.googleapis.com/v1/accounts:${method}?key=demo`;
  const response = await fetch(url, {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ ...fields, returnSecureToken: true }),
  });
  assert.equal(response.status, 200);
  const { idToken, localId } = await response.json();
  return { token: idToken as string, uid: localId as string };
}

export const device = () => login("signUp", {});

export async function setup(clock = Date.now, relay?: Relay) {
  const app = initializeApp({ projectId, databaseURL: `https://${namespace}.firebaseio.com` });
  const auth = getAuth(app);
  const server = service(auth, getDatabase(app), clock, relay);
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  const address = server.address();
  assert(address && typeof address !== "string");
  const { port } = address;

  async function owner(verified = true) {
    const email = randomUUID() + "@example.invalid";
    const password = randomUUID();
    await auth.createUser({ email, password, emailVerified: verified });
    return { email, password, ...await login("signInWithPassword", { email, password }) };
  }

  async function post(token: string, data: object, expected = 200, ownerToken?: string) {
    const response = await fetch(`http://127.0.0.1:${port}/v1`, {
      method: "POST", headers: {
        // The fixture deliberately closes and reopens the same port. Do not
        // reuse a keep-alive socket belonging to the previous listener.
        "content-type": "application/json", connection: "close", authorization: "Bearer " + token,
        ...(ownerToken ? { "x-owner-authorization": "Bearer " + ownerToken } : {}),
      },
      body: JSON.stringify(data), signal: AbortSignal.timeout(8000),
    });
    assert.equal(response.status, expected, (data as { action: string }).action);
    return response.json();
  }

  async function disconnect() {
    const stopped = once(server, "close");
    server.close();
    server.closeAllConnections();
    await stopped;
  }

  async function reconnect() {
    server.listen(port, "127.0.0.1");
    await once(server, "listening");
  }

  async function close() {
    if (server.listening) await disconnect();
    await deleteApp(app);
  }
  return { app, port, owner, post, close, auth, disconnect, reconnect };
}

export async function access(path: string, token?: string, write = false) {
  const url = new URL(`http://${dbHost}/stations/${path}.json`);
  url.searchParams.set("ns", namespace);
  if (token) url.searchParams.set("auth", token);
  const response = await fetch(url, write ? { method: "PUT", body: "true" } : {});
  await response.text();
  return response.status;
}
