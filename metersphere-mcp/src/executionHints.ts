import { checkEntry, nativeActivity, type Entry } from "./pageMemory.js";
import { createHash } from "node:crypto";
import { requirementHints } from "./assetHints.js";
import { z } from "zod";
import type { MeterSphereClient } from "./client.js";

type Reply = Awaited<ReturnType<MeterSphereClient["callNativeTool"]>>;
const hash = (text: string) => createHash("sha256").update(text).digest("hex");
const present = (value: unknown): value is string => typeof value === "string" && !!value.trim();
const contract = z.object({
  contentHash: z.string().regex(/^[a-f0-9]{64}$/),
  supported: z.boolean(),
  case: z.object({
    caseEditType: z.string().nullish(), prerequisite: z.string().nullish(), contentError: z.string().nullish(),
    steps: z.array(z.object({ id: z.string().nullish(), desc: z.string().nullish(), expected: z.string().nullish() })).max(100).nullish(),
  }),
});

// Match ExecutionPlanService.validateCaseDefinition, including whitespace in the original expectation.
function checklist(data: unknown) {
  const parsed = contract.safeParse(data);
  if (!parsed.success) return;
  const { case: source, contentHash, supported } = parsed.data;
  if (present(source.contentError)) return { next: "RESOLVE_CASE_READ_ERROR" };
  const keys = new Set<string>();
  const steps = (source.steps ?? []).map(({ id, desc, expected }, i) => {
    const stepKey = present(id) ? id : "position:" + (i + 1);
    const issues: string[] = [];
    if (keys.has(stepKey) || stepKey.length > 128) issues.push("CHECK_STEP_ID");
    if (!present(desc)) issues.push("MISSING_ACTION");
    if (!present(expected)) issues.push("MISSING_EXPECTATION");
    else if (expected.length > 10000) issues.push("EXPECTATION_TOO_LONG");
    const invalid = issues.length > 0;
    keys.add(stepKey);
    return { originalStepNum: i + 1, stepKey, expectedHash: invalid ? undefined : hash(expected!), needsClarification: invalid, issues };
  });
  return {
    caseHash: contentHash,
    guidance: source.caseEditType?.toUpperCase() === "TEXT" ? "DRAFT_STEPS_FROM_TEXT_FOR_REVIEW" :
      !steps.length ? "ADD_ACTION_AND_EXPECTATION" : !supported ? "CHECK_STEP_DEFINITION" : undefined,
    preparation: present(source.prerequisite) ? "VERIFY_CASE_PREREQUISITE" : "NO_DECLARED_PREREQUISITE",
    next: source.caseEditType?.toUpperCase() === "TEXT" || !supported || !steps.length || steps.some(step => step.needsClarification)
      ? "CLARIFY_CASE" : "VERIFY_DATA_BEFORE_ACTION",
    steps,
  };
}

const binding = z.object({ case: z.object({ caseId: z.string(), projectId: z.string() }) });
const preparation = z.object({ preparation: z.object({
  planId: z.string(), hasMore: z.boolean(), dataVerified: z.literal(false),
  requirements: z.array(z.object({ caseId: z.string() }).passthrough()).min(1).max(30),
}) });

export function prepareCase(data: unknown, caseId: unknown, planId?: unknown, projectId?: string) {
  const source = binding.safeParse(data);
  if (!source.success || source.data.case.caseId !== caseId ||
      (projectId !== undefined && source.data.case.projectId !== projectId)) return;
  const hint = checklist(data);
  if (!hint) return;
  if (planId === undefined) return { ...hint, planData: undefined };
  const parsed = preparation.safeParse(data);
  if (!parsed.success) return;
  const page = parsed.data.preparation;
  if (page.planId !== planId || page.requirements.some(row => row.caseId !== caseId)) return;
  const planData = requirementHints({ items: page.requirements, hasMore: page.hasMore });
  if (!planData) return;
  if (hint.next !== "VERIFY_DATA_BEFORE_ACTION") return { ...hint, planData };
  if (planData.hasMore) return { ...hint, planData, next: "CHECK_REMAINING_REQUIREMENTS" };
  const actions = Object.keys(planData.pageRowsOneBased).filter(key => key !== "VERIFY_ENVIRONMENT_STOCK_AND_RESERVATION");
  const next = actions.length > 1 ? "REVIEW_DATA_REQUIREMENTS" : actions[0] ?? hint.next;
  return { ...hint, planData, next };
}

const sequence = z.number().int().positive().safe();
const fingerprint = z.string().max(128).refine(present);
const observation = z.object({
  itemKey: fingerprint, stepKey: fingerprint,
  kind: z.enum(["OBSERVE", "READ_CONTEXT"]), progressKind: z.literal("NONE"),
  operationFingerprint: fingerprint, informationFingerprint: fingerprint, purpose: z.string().max(500).refine(present),
});
const receipt = z.object({
  acceptedSequences: z.array(sequence).max(50), duplicateSequences: z.array(sequence).max(50).optional(),
  throughSequence: sequence, observationSkipped: z.boolean().optional(),
});
type Read = { digest: string; count: number; first: number; observedAt?: number };
type Stream = { sequence: number; at: number; read?: Read; entry?: Entry };
// Store only a bounded digest and cursor. A late reply cannot rewind another stream or step.
const streams = new WeakMap<MeterSphereClient, Map<string, Stream>>();
const windowMs = 30_000;
function repeatedRead(client: MeterSphereClient, args: Record<string, unknown>, data: unknown) {
  if (!present(args.sessionId) || !present(args.projectId)) return;
  const key = hash(JSON.stringify([args.projectId, args.sessionId]));
  const cache = streams.get(client) ?? new Map<string, Stream>();
  streams.set(client, cache);
  const now = Date.now();
  for (const [id, state] of cache) {
    if (now < state.at || now - state.at > windowMs) cache.delete(id);
  }
  const parsed = receipt.safeParse(data);
  if (!parsed.success || parsed.data.observationSkipped || !Array.isArray(args.events) ||
      !args.events.length || args.events.length > 50) {
    cache.delete(key);
    return;
  }
  const { acceptedSequences, throughSequence, duplicateSequences } = parsed.data;
  let prior = cache.get(key);
  if (prior && prior.sequence >= throughSequence) return;
  // Treat missing, duplicate or out-of-order acknowledgements as a break in continuity.
  const events = args.events;
  let navigation: ReturnType<typeof checkEntry>["advice"];
  const ordered = !duplicateSequences?.length && acceptedSequences.length === args.events.length &&
    acceptedSequences.every((seq, index) => seq === events[index]?.sequence &&
      seq === throughSequence - acceptedSequences.length + index + 1);
  if (ordered) {
    for (const event of args.events) {
      const read = observation.safeParse(event);
      const current: Stream = {sequence: event.sequence, at: now};
      const page = checkEntry(event, prior && prior.sequence + 1 === event.sequence ? prior.entry : undefined, now, windowMs);
      current.entry = page.entry;
      if (navigation?.next !== "PAUSE_AND_RECHECK_PAGE_TARGET") navigation = page.advice;
      const time = event.observedAt;
      if (read.success && (event.pageCheck === undefined || page.route) && (time === undefined || (Number.isSafeInteger(time) && time >= 0))) {
        const digest = hash(JSON.stringify([read.data, page.route]));
        const last = prior?.read;
        const close = last?.observedAt === undefined ? time === undefined :
          time >= last.observedAt && time - last.observedAt <= windowMs;
        const previous = last && last.digest === digest && prior!.sequence + 1 === event.sequence && close ? last : undefined;
        current.read = { digest, observedAt: time, count: (previous?.count ?? 0) + 1, first: previous?.first ?? event.sequence };
      }
      prior = current;
    }
  }
  const state = ordered && prior ? prior : {sequence:throughSequence, at:now};
  cache.delete(key);
  cache.set(key, state);
  if (cache.size > 64) cache.delete(cache.keys().next().value!);
  const read = state.read;
  if (navigation?.next === "PAUSE_AND_RECHECK_PAGE_TARGET" || !read || read.count < 2) return navigation;
  return {
    next: read.count >= 3 ? "RECHECK_STEP_AND_INSPECT_CHANGED_REGION_ONLY" : "CHECK_EXISTING_OBSERVATION_BEFORE_REREAD",
    sequence: throughSequence, unchangedReads: read.count, firstSequence: read.first,
    previousSequence: throughSequence - 1, eventIndexInBatch: args.events.length - 1,
    inspect: "CURRENT_STEP_TARGET", revalidateLiveBusinessValues: true,
  };
}

// Preserve the native text and structured result byte-for-byte. No additional API requests.
export async function callWithExecutionHints(client: MeterSphereClient, name: string, args: Record<string, unknown>): Promise<Reply> {
  const withPlan = name === "metersphere.functional.execution.contract_v2" && args.planId !== undefined;
  const withStock = name === "metersphere.functional.execution.contract_v2" && args.dataCheck !== undefined;
  const review = name === "metersphere.functional.execution.contract_v2" && args.stepCheck !== undefined;
  const strict = withPlan || withStock || review;
  const unavailable: Reply = { isError: true, content: [{ type: "text", text: JSON.stringify({
    code: "PREPARATION_UNAVAILABLE", message: "未获取匹配的用例、数据或步骤检查，请核对范围及服务版本。",
  }) }] };
  const activity = name === "metersphere.execution_flow.activity_append";
  const invalidate = () => {
    if (activity) streams.get(client)?.delete(hash(JSON.stringify([args.projectId, args.sessionId])));
  };
  let reply: Reply;
  try { reply = await client.callNativeTool(name, activity ? nativeActivity(args) : args); }
  catch (error) { invalidate(); throw error; }
  if (reply.isError || reply.content?.[0]?.type !== "text") {
    invalidate();
    return strict && !reply.isError ? unavailable : reply;
  }
  let result: unknown;
  try { result = JSON.parse(reply.content[0].text); }
  catch {
    invalidate();
    return strict && !reply.isError ? unavailable : reply;
  }
  const hint = activity ? repeatedRead(client, args, result) :
    strict ? prepareCase(result, args.caseId, args.planId) : checklist(result);
  if (!hint) return strict ? unavailable : reply;
  if (withStock) {
    const check = z.object({environmentId:z.string()}).safeParse(args.dataCheck);
    const response = z.object({dataPreparation:z.object({environmentId:z.string(), dataVerified:z.literal(false),
      stockSource:z.literal("AGENT_REPORTED"), next:z.enum(["CLARIFY_CASE","READ_PREREQUISITE",
        "CHECK_REMAINING_REQUIREMENTS","REVIEW_DATA_BINDING","REVIEW_EACH_REQUIREMENT",
        "CHECK_LIVE_STOCK","VERIFY_RESERVED_DATA","PREPARE_SHORTFALL"])})}).safeParse(result);
    if (!check.success || !response.success || response.data.dataPreparation.environmentId !== check.data.environmentId)
      return unavailable;
    if (["VERIFY_DATA_BEFORE_ACTION","CHECK_PREREQUISITE_WITHOUT_ASSUMING_DATA"].includes(hint.next))
      hint.next = response.data.dataPreparation.next;
  }
  if (review) {
    const checked=z.object({stepReview:z.object({outcomeVerified:z.literal(false),
      next:z.enum(["REFRESH_CHANGED_CONTRACT","CLARIFY_CASE","RESELECT_ORIGINAL_STEP","RESTORE_ORIGINAL_PATH",
        "REVIEW_EQUIVALENCE","REVIEW_PATH","CHECK_PREREQUISITES","VERIFY_CURRENT_OUTCOME"])})}).safeParse(result);
    if (!checked.success) return unavailable;
    const next=checked.data.stepReview.next;
    if (next!=="VERIFY_CURRENT_OUTCOME" || hint.next==="VERIFY_DATA_BEFORE_ACTION") hint.next=next;
  }
  return { ...reply, content: [...reply.content, { type: "text", text: JSON.stringify({ localExecutionHint: hint }) }] };
}
