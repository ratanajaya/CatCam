import { randomUUID } from "node:crypto";
import { isDeepStrictEqual } from "node:util";
import { z } from "zod";
import { decodeMessage, type Message, type Request } from "./messages.ts";
import type { Ticket } from "./codes.ts";

const id = z.string().regex(/^[A-Za-z0-9_-]{1,128}$/);
const sdp = z.string().max(48000).startsWith("v=0\r\n")
  .includes("a=fingerprint:sha-256 ").includes("UDP/TLS/RTP/SAVPF");
export const operation = z.discriminatedUnion("action", [
  z.strictObject({ action: z.literal("issueCode") }),
  z.strictObject({ action: z.literal("pair"), code: z.string().regex(/^[0-9]{8}$/) }),
  z.strictObject({ action: z.literal("unpair"), stationId: id }),
  z.strictObject({ action: z.literal("challenge") }),
  z.strictObject({ action: z.literal("claim"), stationId: id, challenge: z.uuid() }),
  z.strictObject({ action: z.literal("inspect") }),
  z.strictObject({ action: z.literal("decide"), pendingId: z.uuid(), approve: z.boolean() }),
  z.strictObject({ action: z.literal("revoke"), controllerId: id }),
  z.strictObject({ action: z.literal("status"), stationId: id }),
  z.strictObject({ action: z.literal("heartbeat"), connectionId: z.uuid() }),
  z.strictObject({ action: z.literal("open"), stationId: id, connectionId: z.uuid() }),
  z.strictObject({ action: z.enum(["ice", "watch", "hangup"]), stationId: id, sessionId: z.uuid() }),
  z.strictObject({ action: z.literal("send"), stationId: id, message: z.unknown().transform(decodeMessage),
    sdp: sdp.optional() }),
]);

type Operation = z.infer<typeof operation>;
type Grant = { controllerId: string, ownerId?: string, ticketId?: string };
type Pending = { controllerId: string, ownerId: string, pendingId: string, expiresAtMs: number, email: string };
type Feed = {
  lastContactMs: number;
  connectionId: string;
  sessionId?: string;
  revision?: number;
  // Firebase drops empty arrays. Keep the exact v1 messages as JSON.
  request?: string;
  response?: string;
  offer?: string;
  answer?: string;
  watchingMs?: number;
};
type Station = {
  ticket?: Ticket;
  challenge?: { value: string, expiresAtMs: number };
  pending?: Pending;
  grant?: Grant;
  feed?: Feed;
};

export class Denied extends Error {
  readonly status: number;
  constructor(status: number) { super(); this.status = status; }
}

function requireAccess(condition: unknown, status = 403): asserts condition {
  if (!condition) throw new Denied(status);
}

function isOnline(feed: Feed, now: number): boolean {
  return now >= feed.lastContactMs && now - feed.lastContactMs < 15_000;
}

function deliver(feed: Feed, msg: Message, fromStation: boolean, now: number, description?: string) {
  if (msg.type === "request") {
    requireAccess(!fromStation);
    requireAccess(now >= msg.issuedAtMs && now < msg.expiresAtMs, 410);
    requireAccess(msg.baseRevision === feed.revision, 409);
    const live = msg.command.type === "liveView" && msg.command.enabled;
    requireAccess(Boolean(description) === live, 400);
    if (feed.request) {
      requireAccess(isDeepStrictEqual(JSON.parse(feed.request), msg) && feed.offer === description, 409);
    } else {
      if (description) {
        feed.offer = description;
        feed.watchingMs = now;
      }
      feed.request = JSON.stringify(msg);
      delete feed.response;
    }
  } else {
    requireAccess(fromStation);
    if (msg.type === "state") {
      requireAccess(!description, 400);
      requireAccess(msg.snapshot.revision > (feed.revision ?? -1), 409);
      feed.revision = msg.snapshot.revision;
    } else {
      if (!feed.request && feed.response && isDeepStrictEqual(JSON.parse(feed.response), msg)) {
        requireAccess(description === feed.answer, 409);
        return;
      }
      const pending: Request | undefined = feed.request && JSON.parse(feed.request);
      requireAccess(pending && pending.requestId === msg.requestId, 409);
      requireAccess(!description || (feed.offer && msg.type === "ack" && msg.snapshot.status.liveView), 400);
      if (feed.offer && msg.type === "ack") {
        requireAccess(description, 400);
        requireAccess(now < pending.expiresAtMs, 410);
        feed.answer = description;
      }
      delete feed.offer;
      if (msg.type === "ack") {
        requireAccess(msg.snapshot.revision === pending.baseRevision + 1, 409);
        feed.revision = msg.snapshot.revision;
      }
      delete feed.request;
    }
    feed.response = JSON.stringify(msg);
  }
}

// Called inside one RTDB transaction per Station. Never perform I/O in a retry.
export function apply(station: Station, uid: string, op: Operation, now: number,
                      owner?: { uid: string, email: string }, ticket?: Ticket): object {
  const stationId = ticket?.stationId ?? ("stationId" in op ? op.stationId : uid);
  const feed = station.feed;
  switch (op.action) {
    case "issueCode": {
      requireAccess(ticket && uid === stationId && ticket.expiresAtMs > now);
      if (station.grant) return { stationId, controllerId: station.grant.controllerId };
      if (!station.ticket || station.ticket.expiresAtMs <= now) station.ticket = ticket;
      delete station.challenge;
      delete station.pending;
      return { stationId, code: station.ticket.code, expiresAtMs: station.ticket.expiresAtMs };
    }
    case "pair": {
      requireAccess(ticket && ticket.code === op.code && uid !== stationId && now < ticket.expiresAtMs);
      // A lost HTTP reply can be retried only by the original winner.
      if (station.grant) {
        requireAccess(station.grant.controllerId === uid && station.grant.ticketId === ticket.id);
      } else {
        requireAccess(station.ticket?.id === ticket.id && station.ticket.expiresAtMs > now);
        station.grant = { controllerId: uid, ticketId: ticket.id };
        delete station.ticket;
        delete station.feed;
      }
      return { stationId, controllerId: uid };
    }
    case "unpair":
      requireAccess(station.grant?.controllerId === uid);
      delete station.grant;
      delete station.feed;
      return { revoked: true };
    // Older signed clients can finish their original pairing flow during rollout.
    case "challenge": {
      requireAccess(!station.grant, 409);
      delete station.ticket;
      const expiresAtMs = now + 120_000;
      station.challenge = { value: randomUUID(), expiresAtMs };
      delete station.pending;
      return { stationId, challenge: station.challenge.value, expiresAtMs };
    }
    case "claim": {
      requireAccess(owner && uid !== stationId && station.challenge?.value === op.challenge);
      const { expiresAtMs } = station.challenge;
      requireAccess(now < expiresAtMs, 410);
      delete station.challenge;
      station.pending = { pendingId: randomUUID(), controllerId: uid, ownerId: owner.uid,
        email: owner.email, expiresAtMs };
      return { controllerId: uid, expiresAtMs };
    }
    case "inspect": {
      if (!station.grant && station.ticket && station.ticket.expiresAtMs > now) {
        return { stationId, code: station.ticket.code, expiresAtMs: station.ticket.expiresAtMs };
      }
      const pending = station.pending;
      if (pending && pending.expiresAtMs > now) {
        const { pendingId, controllerId, email, expiresAtMs } = pending;
        return { pendingId, controllerId, email, expiresAtMs };
      }
      return station.grant ? { stationId, controllerId: station.grant.controllerId } : { stationId };
    }
    case "decide": {
      const pending = station.pending;
      requireAccess(pending?.pendingId === op.pendingId);
      requireAccess(now < pending.expiresAtMs, 410);
      delete station.pending;
      if (op.approve) {
        station.grant = { controllerId: pending.controllerId, ownerId: pending.ownerId };
        delete station.feed;
      }
      return { approved: op.approve };
    }
    case "revoke":
      requireAccess(station.grant?.controllerId === op.controllerId);
      delete station.grant;
      delete station.feed;
      return { revoked: true };
    case "heartbeat": {
      requireAccess(station.grant);
      if (!feed || !isOnline(feed, now) || feed.connectionId !== op.connectionId ||
          (feed.watchingMs !== undefined && now - feed.watchingMs >= 15000)) {
        station.feed = { connectionId: op.connectionId, lastContactMs: now };
      } else {
        feed.lastContactMs = now;
        if (feed.request && JSON.parse(feed.request).expiresAtMs <= now) {
          const request: Request = JSON.parse(feed.request);
          feed.response = JSON.stringify({ v: 1, type: "error", scope: request.scope,
            requestId: request.requestId, code: "EXPIRED" });
          delete feed.request;
          delete feed.offer;
        }
      }
      return { ...station.feed, stationId, controllerId: station.grant.controllerId };
    }
    case "status":
      requireAccess(station.grant?.controllerId === uid);
      return feed && isOnline(feed, now) ? { online: true, ...feed }
        : { online: false, lastContactMs: feed?.lastContactMs ?? null };
    case "open": {
      requireAccess(station.grant?.controllerId === uid);
      requireAccess(feed && isOnline(feed, now) && feed.connectionId === op.connectionId, 409);
      const sessionId = randomUUID();
      station.feed = { connectionId: feed.connectionId, lastContactMs: feed.lastContactMs, sessionId };
      return { stationId, controllerId: uid, sessionId };
    }
    case "watch":
    case "ice":
    case "hangup": {
      requireAccess(station.grant && (station.grant.controllerId === uid || stationId === uid));
      requireAccess(feed && isOnline(feed, now) && feed.sessionId === op.sessionId, 409);
      if (op.action === "ice") return {};
      if (op.action === "hangup") {
        station.feed = { connectionId: feed.connectionId, lastContactMs: feed.lastContactMs };
        return { closed: true };
      }
      requireAccess(uid === station.grant.controllerId && feed.watchingMs !== undefined);
      requireAccess(now - feed.watchingMs < 15000, 410);
      feed.watchingMs = now;
      if (feed.answer) delete feed.answer;
      return { active: true };
    }
    case "send": {
      const { scope } = op.message;
      requireAccess(station.grant && (uid === stationId || uid === station.grant.controllerId));
      requireAccess(scope.stationId === stationId && scope.controllerId === station.grant.controllerId);
      requireAccess(feed && isOnline(feed, now) && feed.sessionId === scope.sessionId, 409);
      deliver(feed, op.message, uid === stationId, now, op.sdp);
      return { accepted: true };
    }
  }
}
