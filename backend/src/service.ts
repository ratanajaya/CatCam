import { createServer, type IncomingMessage } from "node:http";
import type { Auth } from "firebase-admin/auth";
import type { Database } from "firebase-admin/database";
import { ZodError } from "zod";
import { apply, Denied, operation } from "./access.ts";
import { ice, type Relay } from "./ice.ts";
import { routeCode } from "./codes.ts";

async function readOperation(req: IncomingMessage) {
  if (req.headers["content-type"]?.split(";")[0] !== "application/json") throw new Denied(415);
  const chunks: Buffer[] = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > 64 * 1024) throw new Denied(413);
    chunks.push(chunk);
  }
  try {
    return operation.parse(JSON.parse(Buffer.concat(chunks).toString("utf8")));
  } catch (error) {
    if (error instanceof SyntaxError || error instanceof ZodError) throw new Denied(400);
    throw error;
  }
}

async function verify(auth: Auth, bearer?: string) {
  if (!bearer?.startsWith("Bearer ")) throw new Denied(401);
  const token = await auth.verifyIdToken(bearer.slice(7), true).catch(() => { throw new Denied(401); });
  if (!/^[A-Za-z0-9_-]{1,128}$/.test(token.uid)) throw new Denied(403);
  return token;
}

export function service(auth: Auth, db: Database, clock = Date.now, relay?: Relay) {
  return createServer(async (req, res) => {
    res.setHeader("Content-Type", "application/json");
    res.setHeader("Cache-Control", "no-store");
    try {
      if (req.method !== "POST" || req.url !== "/v1") throw new Denied(404);
      const device = await verify(auth, req.headers.authorization);
      if (device.firebase.sign_in_provider !== "anonymous") throw new Denied(403);
      const op = await readOperation(req);
      let owner: { uid: string, email: string } | undefined;
      if (op.action === "claim") {
        const login = await verify(auth, req.headers["x-owner-authorization"]?.toString());
        if (login.firebase.sign_in_provider !== "password" || !login.email || !login.email_verified ||
            clock() - login.auth_time * 1000 > 300_000) throw new Denied(403);
        owner = { uid: login.uid, email: login.email };
      }

      const ticket = op.action === "pair" || op.action === "issueCode"
        ? await routeCode(db, device.uid, op, clock) : undefined;
      const stationId = ticket?.stationId ?? ("stationId" in op ? op.stationId : device.uid);
      const ref = db.ref("stations").child(stationId);
      let result: object | undefined;
      let denied: Denied | undefined;
      const tx = await ref.transaction(value => {
        // RTDB may first invoke the callback with an empty local cache. A no-op
        // write still compares the server version and retries against fresh data.
        const station = structuredClone(value ?? {});
        denied = undefined;
        const nowMs = clock();
        try {
          result = { ...apply(station, device.uid, op, nowMs, owner, ticket), nowMs };
          return station;
        } catch (error) {
          if (!(error instanceof Denied)) throw error;
          denied = error;
          return value;
        }
      }, undefined, false);
      if (denied) throw denied;
      if (!tx.committed || !result) throw new Denied(409);
      res.end(JSON.stringify(op.action === "ice" ? { ...result, ...ice(relay, clock()) } : result));
    } catch (error) {
      res.statusCode = error instanceof Denied ? error.status : 503;
      res.end(JSON.stringify({ error: res.statusCode }));
    }
  });
}
