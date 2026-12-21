import { isDeepStrictEqual as equal } from "node:util";
import type { Code, Command, Message, Reply, Request, Scope, Snapshot, State, Status } from "./messages.ts";

export function serverTimeMs(serverMs: number, sampledAtMs: number, elapsedMs: number): number | null {
  const age = elapsedMs - sampledAtMs;
  if (![serverMs, sampledAtMs, elapsedMs].every(Number.isSafeInteger) ||
      serverMs < 0 || sampledAtMs < 0 || age < 0 || age > 60_000 ||
      !Number.isSafeInteger(serverMs + age)) return null;
  return serverMs + age;
}

function targets(command: Command, status: Status): boolean {
  const activeId = status.recording?.current ? status.recording.recordingId : undefined;
  switch (command.type) {
    case "startRecording": return activeId === undefined;
    case "stopRecording":
    case "switchLens": return activeId === command.recordingId;
    default: return true;
  }
}

// Reference behavior for a serialized Station command stream.
export class StationSession {
  private readonly scope: Scope;
  private readonly history = new Map<string, { request: Request, reply: Reply }>();
  private lastTime = 0;
  private closed = false;
  private current: Snapshot;

  constructor(scope: Scope, initial: Status) {
    this.scope = structuredClone(scope);
    this.current = { revision: 0, status: structuredClone(initial) };
  }

  get snapshot(): Snapshot { return structuredClone(this.current); }

  close() {
    this.closed = true;
    this.history.clear();
  }

  publish(status: Status): State {
    if (this.closed || this.current.revision === Number.MAX_SAFE_INTEGER) throw new Error("Session exhausted");
    this.current = { revision: this.current.revision + 1, status: structuredClone(status) };
    return { v: 1, type: "state", scope: structuredClone(this.scope), snapshot: this.snapshot };
  }

  handle(request: Request, authorized: boolean, nowMs: number | null, execute: (command: Command) => Status): Reply {
    const reject = (code: Code): Reply => ({
      v: 1, type: "error", scope: structuredClone(request.scope), requestId: request.requestId, code,
    });
    if (this.closed || !authorized || !equal(request.scope, this.scope)) return reject("DENIED");
    if (nowMs === null || !Number.isSafeInteger(nowMs) || nowMs < this.lastTime) return reject("CLOCK");
    this.lastTime = nowMs;
    for (const [key, entry] of this.history) {
      if (entry.request.expiresAtMs <= nowMs) this.history.delete(key);
    }
    if (nowMs < request.issuedAtMs) return reject("FUTURE");
    if (nowMs >= request.expiresAtMs) return reject("EXPIRED");
    const previous = this.history.get(request.requestId);
    if (previous) return equal(previous.request, request) ? structuredClone(previous.reply) : reject("CONFLICT");

    let reply: Reply;
    if (request.baseRevision !== this.current.revision) reply = reject("STALE");
    else if (!targets(request.command, this.current.status)) reply = reject("CONFLICT");
    else {
      try {
        const { scope, snapshot } = this.publish(execute(structuredClone(request.command)));
        reply = { v: 1, type: "ack", scope, requestId: request.requestId, snapshot };
      } catch {
        this.close();
        return reject("FAILED");
      }
    }
    this.history.set(request.requestId, structuredClone({ request, reply }));
    return reply;
  }
}

export class ControllerSession {
  private readonly scope: Scope;
  private closed = false;
  private pending?: Request;
  private current?: Snapshot;

  constructor(scope: Scope) { this.scope = structuredClone(scope); }

  get snapshot(): Snapshot | undefined { return structuredClone(this.current); }
  get ready(): boolean { return !this.closed && !!this.current && !this.pending; }

  close() {
    this.closed = true;
    this.pending = undefined;
    this.current = undefined;
  }

  begin(request: Request): boolean {
    if (!this.ready || !equal(request.scope, this.scope) || request.baseRevision !== this.current?.revision) return false;
    this.pending = structuredClone(request);
    return true;
  }

  receive(message: Message): boolean {
    if (this.closed || !equal(message.scope, this.scope) || message.type === "request") return false;
    if (message.type === "state") {
      if (message.snapshot.revision <= (this.current?.revision ?? -1)) return false;
      this.current = structuredClone(message.snapshot);
      return true;
    }
    if (!this.pending || message.requestId !== this.pending.requestId) return false;
    if (message.type === "error") this.close();
    else {
      if (message.snapshot.revision !== this.pending.baseRevision + 1) return false;
      this.pending = undefined;
      if (message.snapshot.revision > this.current!.revision) this.current = structuredClone(message.snapshot);
    }
    return true;
  }
}
