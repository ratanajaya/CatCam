import { randomInt, randomUUID } from "node:crypto";
import type { Database } from "firebase-admin/database";
import { Denied } from "./access.ts";

export type Ticket = { stationId: string, code: string, id: string, expiresAtMs: number };
type Window = { until: number, devices: Record<string, number>, total: number };
type Directory = {
  tickets?: Record<string, Ticket>;
  issueCode?: Window;
  pair?: Window;
};

// This private directory contains short-lived routing information only. An
// entry alone cannot grant access. The Station transaction checks and consumes
// the corresponding ticket, including when two Controllers submit it at once.
export async function routeCode(db: Database, uid: string, op: { action: "issueCode" } |
    { action: "pair", code: string }, clock: () => number): Promise<Ticket> {
  let ticket: Ticket | undefined;
  const result = await db.ref("pairing").transaction((value: Directory | null) => {
    const now = clock();
    const directory = value ?? {};
    const tickets = directory.tickets ??= {};
    for (const [key, item] of Object.entries(tickets)) {
      if (item.expiresAtMs <= now) delete tickets[key];
    }
    // Bound both directory size and attempts across API replicas, including
    // repeated attempts with fresh anonymous identities. Count misses too.
    const key = "d_" + uid;
    let window = directory[op.action];
    if (!window || window.until <= now) {
      window = directory[op.action] = { until: now + 60_000, devices: {}, total: 0 };
    }
    if (window.total >= 30 || (window.devices[key] ?? 0) >= 5) return;
    window.total++;
    window.devices[key] = (window.devices[key] ?? 0) + 1;
    if (op.action === "pair") {
      ticket = tickets["c_" + op.code];
    } else {
      let code: string;
      do { code = randomInt(100_000_000).toString().padStart(8, "0"); } while (tickets["c_" + code]);
      ticket = { stationId: uid, code, id: randomUUID(), expiresAtMs: now + 600_000 };
      tickets["c_" + code] = ticket;
    }
    return directory;
  }, undefined, false);
  if (!result.committed) throw new Denied(429);
  if (!ticket) throw new Denied(403);
  return ticket;
}
