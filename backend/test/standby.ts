import { randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
import { decodeMessage, type Command, type Snapshot, type Scope } from "../src/messages.ts";

type Post = (body: object) => Promise<any>;
type Receiver = {
  offer(settings: object): Promise<string>, sample(answer: string): Promise<void>,
  maintain?(snapshot: Snapshot, send: (command: Command) => Promise<Snapshot>, watch: () => Promise<void>): Promise<void>,
};

/** A normal paired client. No instrumentation, privileged tokens or Station-side ADB calls. */
export async function checkStandby(stationId: string, post: Post, receiver: Receiver) {
  const status = () => post({ action: "status", stationId });
  const presence = await status();
  if (!presence.online) throw Error("Station offline");
  if (presence.watchingMs && presence.nowMs - presence.watchingMs < 15000) throw Error("Viewer active");
  const opened = await post({ action: "open", stationId, connectionId: presence.connectionId });
  const scope: Scope = { stationId, controllerId: opened.controllerId, sessionId: opened.sessionId };
  const session = (action: string) => post({ action, stationId, sessionId: scope.sessionId });
  try {
    const offer = await receiver.offer(await session("ice"));
    const until = performance.now() + 30000;
    const requestId = randomUUID();
    let sent = false;
    while (performance.now() < until) {
      const feed = await status();
      if (!feed.online || feed.sessionId !== scope.sessionId) throw Error("Session ended");
      if (feed.response) {
        const message = decodeMessage(JSON.parse(feed.response));
        if (message.scope.controllerId !== scope.controllerId || message.scope.stationId !== stationId ||
            message.scope.sessionId !== scope.sessionId) throw Error("Wrong scope");
        if (!sent && message.type === "state") {
          await post({ action: "send", stationId, sdp: offer, message: {
            v: 1, type: "request", scope, requestId, baseRevision: message.snapshot.revision,
            issuedAtMs: feed.nowMs, expiresAtMs: feed.nowMs + 14000, command: { type: "liveView", enabled: true },
          } });
          sent = true;
        } else if (sent && message.type === "ack" && message.requestId === requestId &&
            message.snapshot.status.liveView && feed.answer) {
          await session("watch");
          await receiver.sample(feed.answer);
          await session("watch");
          if (receiver.maintain) {
            let snapshot = message.snapshot;
            await receiver.maintain(snapshot, async command => {
              const current = await status();
              if (current.sessionId !== scope.sessionId || !current.online) throw Error("Session lost");
              const id = randomUUID();
              await post({ action: "send", stationId, message: {
                v: 1, type: "request", scope, requestId: id, baseRevision: snapshot.revision,
                issuedAtMs: current.nowMs, expiresAtMs: current.nowMs + 14000, command,
              } });
              const deadline = performance.now() + 14000;
              while (performance.now() < deadline) {
                await sleep(450);
                const next = await status();
                if (!next.online || next.sessionId !== scope.sessionId) throw Error("Session lost");
                if (!next.response) continue;
                const reply = decodeMessage(JSON.parse(next.response));
                if (reply.scope.sessionId !== scope.sessionId || reply.scope.controllerId !== scope.controllerId ||
                    reply.scope.stationId !== scope.stationId) throw Error("Wrong scope");
                if (reply.type === "error" && reply.requestId === id) throw Error("Command refused");
                if (reply.type === "ack" && reply.requestId === id) return snapshot = reply.snapshot;
              }
              throw Error("Missing maintenance reply");
            }, async () => { await session("watch"); });
          }
          return { recording: !!message.snapshot.status.recording?.current, lens: message.snapshot.status.lens };
        } else if (message.type === "error") throw Error("Station rejected request");
      }
      await sleep(350);
    }
    throw Error("Station timeout");
  } finally {
    await session("hangup");
  }
}
