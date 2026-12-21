import { z } from "zod";

const id = z.string().regex(/^[a-zA-Z0-9_-]{1,128}$/);
const ms = z.int().nonnegative();
const lens = z.enum(["FRONT", "REAR"]);
const clip = z.strictObject({ clipId: id, lens });
const recording = z.strictObject({
  recordingId: id,
  current: clip.optional(),
  completed: z.array(clip),
  deadlineMs: ms.positive().optional(),
  reason: z.enum(["MANUAL", "EXPIRED", "STORAGE", "THERMAL", "FAILED"]).optional(),
}).refine(({ current, reason, completed }) => {
  if ((current === undefined) !== (reason !== undefined)) return false;
  const clips = current ? [...completed, current] : completed;
  return new Set(clips.map(c => c.clipId)).size === clips.length;
});

const scope = z.strictObject({ stationId: id, controllerId: id, sessionId: id });
const status = z.strictObject({
  lens,
  liveView: z.boolean(),
  intercom: z.boolean(),
  recording: recording.optional(),
}).refine(s => !s.recording?.current || s.recording.current.lens === s.lens);
const snapshot = z.strictObject({ revision: ms, status });

const command = z.discriminatedUnion("type", [
  z.strictObject({ type: z.literal("readStatus") }),
  z.strictObject({ type: z.literal("liveView"), enabled: z.boolean() }),
  z.strictObject({ type: z.literal("intercom"), enabled: z.boolean() }),
  z.strictObject({ type: z.literal("startRecording"), durationMs: ms.positive().optional() }),
  z.strictObject({ type: z.literal("stopRecording"), recordingId: id }),
  z.strictObject({ type: z.literal("switchLens"), lens, recordingId: id.optional() }),
  z.strictObject({ type: z.literal("deleteClip"), recordingId: id, clipId: id }),
]);

const envelope = { v: z.literal(1), scope };
const request = z.strictObject({
  ...envelope,
  type: z.literal("request"),
  requestId: id,
  baseRevision: ms.lt(Number.MAX_SAFE_INTEGER),
  issuedAtMs: ms,
  expiresAtMs: ms,
  command,
}).refine(r => r.expiresAtMs > r.issuedAtMs && r.expiresAtMs - r.issuedAtMs <= 30_000);

const code = z.enum(["DENIED", "CLOCK", "FUTURE", "EXPIRED", "CONFLICT", "STALE", "FAILED"]);
const message = z.discriminatedUnion("type", [
  request,
  z.strictObject({ ...envelope, type: z.literal("state"), snapshot }),
  z.strictObject({ ...envelope, type: z.literal("ack"), requestId: id, snapshot }),
  z.strictObject({ ...envelope, type: z.literal("error"), requestId: id, code }),
]);

export type Scope = z.infer<typeof scope>;
export type Status = z.infer<typeof status>;
export type Snapshot = z.infer<typeof snapshot>;
export type Command = z.infer<typeof command>;
export type Request = z.infer<typeof request>;
export type Message = z.infer<typeof message>;
export type Reply = Extract<Message, { type: "ack" | "error" }>;
export type State = Extract<Message, { type: "state" }>;
export type Code = z.infer<typeof code>;

export function decodeMessage(value: unknown): Message {
  return message.parse(value);
}
