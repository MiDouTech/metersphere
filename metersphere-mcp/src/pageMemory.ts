import { createHash } from "node:crypto";
import { z } from "zod";

const digest = (parts: unknown[]) => createHash("sha256").update(JSON.stringify(parts)).digest("hex");
const sha = z.string().regex(/^[0-9a-f]{64}$/);
const key = z.string().min(1).max(128).refine(s => !!s.trim());
const pageEvent = z.object({
  sequence: z.number().int().safe().positive(), observedAt: z.number().int().safe().nonnegative(),
  itemKey: key, stepKey: key, resultRefs: z.array(key).min(1).max(10),
  kind: z.enum(["NAVIGATE", "OBSERVE", "READ_CONTEXT"]),
  progressKind: z.enum(["NEW_INFORMATION", "NONE"]),
  pageCheck: z.object({entryHash: sha, targetHash: sha, observedHash: sha}).strict(),
});

// Local-only structural comparison. Never forward arbitrary page metadata to the audit log.
export function nativeActivity(args: Record<string, unknown>) {
  if (!Array.isArray(args.events)) return args;
  return { ...args, events: args.events.map(event => {
    if (!event || typeof event !== "object" || !("pageCheck" in event)) return event;
    const {pageCheck, ...native} = event;
    return native;
  }) };
}

export type Entry = {
  route: string; step: string; refs: string[]; sequence: number; at: number; observedAt: number;
};
type Advice = {
  next: "PAUSE_AND_RECHECK_PAGE_TARGET" | "REVIEW_PRIOR_NAVIGATION_ONLY";
  sequence: number; navigationSequence?: number;
  basis: "HOST_REPORTED_STRUCTURE"; revalidateLiveBusinessValues: true;
};

// The server validates reference ownership, not the truth of host-provided fingerprints.
export function checkEntry(input: unknown, previous: Entry | undefined, now: number, ttl: number):
    { route?: string; entry?: Entry; advice?: Advice } {
  const parsed = pageEvent.safeParse(input);
  if (!parsed.success) return {};
  const {pageCheck, sequence, observedAt, itemKey, stepKey, resultRefs, kind, progressKind} = parsed.data;
  const {entryHash, targetHash, observedHash} = pageCheck;
  const context = {sequence, basis: "HOST_REPORTED_STRUCTURE", revalidateLiveBusinessValues: true} as const;
  if (observedHash !== targetHash) {
    return {advice: {...context, next: "PAUSE_AND_RECHECK_PAGE_TARGET"}};
  }
  const route = digest([itemKey, entryHash, targetHash]);
  const step = digest([stepKey]);
  const refs = resultRefs.map(ref => digest([ref]));
  if (kind === "NAVIGATE") {
    if (progressKind !== "NEW_INFORMATION") return {};
    return {entry: {route, step, refs, sequence, at: now, observedAt}};
  }
  if (!previous || previous.route !== route || now < previous.at || now - previous.at > ttl ||
      observedAt < previous.observedAt || observedAt - previous.observedAt > ttl) return {route};
  if (previous.refs.length + refs.length > 50 || refs.some(ref => previous.refs.includes(ref))) return {route};
  const entry = {...previous, refs: previous.refs.concat(refs)};
  if (previous.step === step) return {route, entry};
  return {route, entry, advice: {...context, next:"REVIEW_PRIOR_NAVIGATION_ONLY", navigationSequence:previous.sequence}};
}
