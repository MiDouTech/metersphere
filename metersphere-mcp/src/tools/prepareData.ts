import { createHash } from "node:crypto";
import { lstat, readFile, writeFile } from "node:fs/promises";
import { isAbsolute, join } from "node:path";
import { z } from "zod";
import type { MeterSphereClient } from "../client.js";
import { availableRoutes, readAdvice, recipeKey } from "./preparationRecipe.js";
import { observe, rankLocal, reportedFeedback } from "./preparationFeedback.js";
import { prepareCase } from "../executionHints.js";

const id = z.string().regex(/^[A-Za-z0-9_][A-Za-z0-9_-]{0,63}$/).refine(s => !s.startsWith("msat_"));
const count = z.number().int().min(1).max(100);
const sha = z.string().regex(/^[a-f0-9]{64}$/);
const digest = (s: string) => createHash("sha256").update(s).digest("hex");
const requirement = z.object({
  assetId:id,versionId:id,revision:z.union([z.number().int().safe().nonnegative(),z.string().regex(/^[0-9]{1,20}$/)]),
}).strict();
const input = z.object({
  requirement:requirement.optional(),
  projectId: id, caseId: id, planId: id.optional(), environmentId: id,
  action: z.enum(["plan", "preview_batch", "create_batch", "check_batch", "feedback"]),
  feedback: reportedFeedback.optional(),
  recipeKey: recipeKey.optional(), availableRoutes: availableRoutes.optional(),
  required: count.optional(), reservedRefs: z.array(id).max(100).optional(),
  scenarioId: id.optional(), previewHash: sha.optional(), confirm: z.literal(true).optional(),
}).strict();
type Input = z.infer<typeof input>;
const approval = z.object({
  requirement:requirement.optional(),
  projectId: id, userId: id, caseId: id, planId: id.optional(), environmentId: id, scenarioId: id,
  mspUrl: z.string().url(), contentHash: sha, policyHash: sha, requestId: z.string().uuid(),
  required: count, expiresAt: z.number().int().safe(), testOnly: z.literal(true),
  recipeBinding: z.object({ recipeKey, id, version: z.number().int().positive() }).strict().optional(),
  createUrl: z.string().url(), inventoryUrl: z.string().url(),
}).strict();
type Policy = z.infer<typeof approval>;
const inventory = z.object({
  requestId: z.string(), environmentId: id, scenarioId: id, projectId: id, caseId: id,
  state: z.enum(["NOT_STARTED","PENDING","PARTIAL","COMPLETE","FAILED"]),
  reservedRefs: z.array(id).max(100), createdRefs: z.array(id).max(100),
}).strict();
const reply = (body: object, isError = false) => ({
  isError, content: [{ type: "text" as const, text: JSON.stringify(body) }],
});
function endpoint(raw: string) {
  const url = new URL(raw);
  if (url.username || url.password || url.search || url.hash ||
    !(url.protocol === "https:" || url.protocol === "http:" && url.hostname === "127.0.0.1")) throw Error();
  return url;
}

async function policy(root: string, args: Input, userId: string, client: MeterSphereClient) {
  if (!root || !isAbsolute(root) || !(await lstat(root)).isDirectory() || !args.scenarioId) throw Error();
  const file = join(root, "scenario-" + args.scenarioId + ".json");
  const info = await lstat(file);
  if (!info.isFile() || info.size > 16384) throw Error();
  const p = approval.parse(JSON.parse(await readFile(file, "utf8")));
  if (JSON.stringify(p.requirement)!==JSON.stringify(args.requirement) || p.projectId !== args.projectId || p.userId !== userId || p.caseId !== args.caseId ||
    p.planId !== args.planId || p.environmentId !== args.environmentId || p.scenarioId !== args.scenarioId ||
    p.mspUrl !== client.serviceUrl || p.expiresAt <= Date.now() ||
    endpoint(p.createUrl).origin !== endpoint(p.inventoryUrl).origin || p.createUrl === p.inventoryUrl) throw Error();
  return p;
}

// Only the trusted execution host supplies the business credential. Never forward MSP headers.
async function business(p: Policy, quantity?: number) {
  const url = endpoint(quantity === undefined ? p.inventoryUrl : p.createUrl);
  const headers = new Headers({ Accept: "application/json" });
  const key = process.env.MS_DATA_PREP_BUSINESS_TOKEN;
  if (key) {
    if (key === process.env.MS_AGENT_TOKEN || key.startsWith("msat_") || url.protocol !== "https:" ||
        process.env.MS_DATA_PREP_BUSINESS_ORIGIN !== url.origin) throw Error();
    headers.set("Authorization","Bearer " + key);
  }
  const init: RequestInit = { headers, signal: AbortSignal.timeout(10000), redirect: "error" };
  if (quantity === undefined) url.searchParams.set("requestId",p.requestId);
  else {
    headers.set("Content-Type","application/json");
    headers.set("Idempotency-Key",p.requestId);
    init.method = "POST";
    const { projectId, caseId, environmentId, scenarioId, requestId } = p;
    init.body = JSON.stringify({ projectId, caseId, environmentId, scenarioId, requestId, quantity });
  }
  const response = await fetch(url,init);
  if (!response.ok || quantity !== undefined || !response.body) {
    await response.body?.cancel();
    if (!response.ok || quantity === undefined) throw Error();
    return;
  }
  const reader = response.body.getReader();
  const chunks: Buffer[] = [];
  let size = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      if ((size += value.byteLength) > 32768) throw Error();
      chunks.push(Buffer.from(value));
    }
  } finally { await reader.cancel(); }
  const result = inventory.parse(JSON.parse(Buffer.concat(chunks).toString("utf8")));
  const refs = [...result.reservedRefs,...result.createdRefs];
  if (result.requestId !== p.requestId || result.environmentId !== p.environmentId ||
      result.scenarioId !== p.scenarioId || result.projectId !== p.projectId || result.caseId !== p.caseId ||
      new Set(refs).size !== refs.length || result.state === "NOT_STARTED" && result.createdRefs.length) throw Error();
  return result;
}

async function exists(path: string) {
  try { await lstat(path); return true; }
  catch (e) { if ((e as NodeJS.ErrnoException).code !== "ENOENT") throw e; return false; }
}

async function run(client: MeterSphereClient, raw: Record<string,unknown>) {
  let stage = "INPUT";
  let submitted = false;
  try {
    const args = input.parse(raw);
    const { action, projectId, caseId, planId, environmentId } = args;
    if (args.requirement && !planId) throw Error();
    const planning=action==="plan" || action==="feedback";
    if ((action==="feedback")!==!!args.feedback || (action==="create_batch")!==!!args.previewHash ||
        (action==="feedback" || action==="create_batch")!==!!args.confirm) throw Error();
    if (planning ? args.scenarioId : !args.scenarioId || args.required || args.reservedRefs) throw Error();
    if (!!args.recipeKey !== !!args.availableRoutes || (!planning && args.recipeKey)) throw Error();
    stage = "CONTRACT";
    const reserved = args.reservedRefs && new Set(args.reservedRefs).size;
    const dataCheck = planning ? { environmentId, required: args.required, reserved,
      ...(args.recipeKey ? { recipeKey: args.recipeKey, availableRoutes: args.availableRoutes } : {}) } : undefined;
    const res = await client.callNativeTool("metersphere.functional.execution.contract_v2",
      { projectId, caseId, ...(planId ? { planId } : {}), ...(dataCheck ? { dataCheck } : {}) });
    if (res.isError || res.content[0]?.type !== "text") throw Error();
    const data = JSON.parse(res.content[0].text);
    const hint = prepareCase(data,caseId,planId,projectId);
    if (!hint) throw Error();
    const rows = data.preparation?.requirements ?? [];
    const multiple=rows.length>1;
    const selected=args.requirement;
    const matches=selected ? rows.filter((row:Record<string,unknown>)=>row.assetId===selected.assetId &&
      row.versionId===selected.versionId && String(row.revision)===String(selected.revision)) : rows;
    const declared=matches.length===1 && matches[0].status==="REUSABLE" ? matches[0].quantity : undefined;
    const blocked = !["VERIFY_DATA_BEFORE_ACTION","CHECK_PREREQUISITE_WITHOUT_ASSUMING_DATA"].includes(hint.next) ||
      multiple && !selected || !!selected && (declared===undefined || !multiple || hint.next!=="VERIFY_DATA_BEFORE_ACTION");
    if (blocked && action !== "check_batch") {
      const review=multiple && !selected && hint.next==="VERIFY_DATA_BEFORE_ACTION";
      const requirements=multiple ? rows.map((row:Record<string,unknown>,index:number)=>{
        const ref=requirement.safeParse({assetId:row.assetId,versionId:row.versionId,revision:row.revision});
        const eligible=hint.planData?.pageRowsOneBased.VERIFY_ENVIRONMENT_STOCK_AND_RESERVATION?.includes(index+1);
        return {row:index+1,requirement:ref.success ? ref.data : undefined,quantity:row.quantity,
          next:eligible ? "CHECK_LIVE_STOCK" : "RECHECK_DATA_BINDING"};
      }) : undefined;
      return reply({next:review ? "REVIEW_EACH_REQUIREMENT" : selected ? "RECHECK_DATA_BINDING" : hint.next,
        requirements,dataVerified:false,createAllowed:false},action!=="plan" || !!selected);
    }
    async function identity() {
      const actor = await client.callNativeTool("metersphere.project.permissions.get",{projectId});
      if (actor.isError || actor.content[0]?.type !== "text") throw Error();
      return z.object({projectId:z.literal(projectId),userId:id}).parse(JSON.parse(actor.content[0].text));
    }
    if (planning) {
      if (declared !== undefined && args.required !== undefined && declared !== args.required) throw Error();
      const required = count.optional().parse(declared ?? args.required);
      const missing = required && reserved !== undefined ? Math.max(0, required-reserved) : undefined;
      const next = !required ? "READ_PREREQUISITE" : missing === undefined ? "CHECK_LIVE_STOCK" :
        missing === 0 ? "VERIFY_RESERVED_DATA" : "PREPARE_SHORTFALL";
      const guide = data.dataPreparation;
      if (multiple) {
        // The native contract deliberately does not rank a combined inventory.
        if (guide?.environmentId!==environmentId || guide.next!=="REVIEW_EACH_REQUIREMENT" ||
            guide.dataVerified!==false || !selected || !required || args.feedback) throw Error();
        return reply({environmentId,requirement:selected,required,reserved,missing,next,dataVerified:false,
          createAllowed:false,routes:missing ? args.availableRoutes ?? ["AI_UI_DB","BATCH_API"] : [],
          reuseUnavailable:args.recipeKey ? "MULTIPLE_REQUIREMENTS" : undefined,
          instructions:"Use stock reserved only for this requirement. Do not double-count across requirements. Batch approval must bind this exact requirement. Verify state independently."});
      }
      if (guide?.environmentId !== environmentId || guide.next !== next || guide.missing !== missing ||
          guide.dataVerified !== false || guide.required !== required) throw Error();
      const advice=missing && args.availableRoutes ? readAdvice(guide.reuse,args.availableRoutes,missing) : undefined;
      let reuse:unknown=advice;
      if (args.feedback && (!advice || !missing || !args.recipeKey || !client.serviceUrl)) throw Error();
      if (advice && missing && args.recipeKey && client.serviceUrl) {
        stage="IDENTITY";
        const context={serviceUrl:client.serviceUrl,userId:(await identity()).userId,projectId,
          environmentId,recipeKey:args.recipeKey,quantity:missing};
        if (args.feedback) {
          stage="FEEDBACK";
          const f=args.feedback;
          const match=advice.candidates.find(x=>x.recipe.route===f.route && x.id===f.id && x.version===f.version);
          if (!match || match.recipe.validUntil<=Date.now()) throw Error();
          const status=await observe(context,f,f.evidenceHash,f.elapsedMs,f.outcome);
          const failed=status==="UNAVAILABLE" || status==="CONFLICT";
          return reply({status,source:"OPERATOR_REPORTED",executionAuthorized:false,dataVerified:false,createAllowed:false,
            ...(failed ? {message:"请核对证据是否重复、方法版本和本机记录权限。"} : {})},failed);
        }
        reuse=await rankLocal(context,advice);
      }
      return reply({ environmentId, required, reserved, missing, dataVerified:false, createAllowed:false, next,
        routes: missing ? args.availableRoutes ?? ["AI_UI_DB","BATCH_API"] : [],
        reuse,
        instructions: "Use only authorized target tools. Check tenant, test environment and write confirmation. Read back distinct eligible records and their state. Never retry an unknown write.",
      });
    }
    stage = "IDENTITY";
    const {userId}=await identity();
    stage = "APPROVAL";
    const root = process.env.MS_DATA_PREP_ROOT ?? "";
    const p = await policy(root,args,userId,client);
    if (action !== "check_batch" && (multiple && (p.recipeBinding || data.dataPreparation?.next!=="CHECK_LIVE_STOCK" ||
        data.dataPreparation.dataVerified!==false) || data.contentHash !== p.contentHash || data.policyHash !== p.policyHash ||
        declared !== undefined && declared !== p.required)) throw Error();
    const marker = join(root, p.requestId+".started");
    stage = "INVENTORY";
    const before = (await business(p))!;
    const stockHash = (refs: string[]) => digest(JSON.stringify(refs.slice().sort()));
    const summary = async (info: typeof before) => {
      const refs = [...info.reservedRefs,...info.createdRefs];
      let complete = false;
      let feedbackStatus;
      if ((info.state === "COMPLETE" || info.state === "FAILED") && await exists(marker)) {
        const claim = JSON.parse(await readFile(marker,"utf8"));
        const matched = claim.stockHash === stockHash(info.reservedRefs) &&
          claim.policyHash === digest(JSON.stringify(p)) && !blocked && data.contentHash === p.contentHash &&
          data.policyHash === p.policyHash && (declared === undefined || declared === p.required);
        complete = matched && info.state==="COMPLETE" && refs.length===p.required && claim.quantity===info.createdRefs.length;
        const elapsedMs=Math.max(1,Date.now()-claim.time);
        if (matched && p.recipeBinding && (complete || info.state==="FAILED") &&
            claim.quantity===p.required-info.reservedRefs.length && claim.quantity>0 &&
            info.createdRefs.length<=claim.quantity && Number.isSafeInteger(claim.time) &&
            claim.time<=Date.now() && elapsedMs<=86400000) {
          const {recipeKey,id,version}=p.recipeBinding;
          feedbackStatus=await observe({serviceUrl:client.serviceUrl,userId,projectId,environmentId,recipeKey,
            quantity:claim.quantity},{id,version,route:"BATCH_API"},p.requestId,elapsedMs,complete ? "CONFIRMED" : "FAILED");
        }
      }
      return reply({ requestId:p.requestId, state:info.state, required:p.required, observed:refs.length,
        next:complete ? "VERIFY_BUSINESS_STATE" : "RECONCILE_ONLY", dataVerified:false,
        refs:complete ? refs : undefined, createAllowed:false, feedbackStatus }, !complete);
    };
    if (action === "check_batch" || before.state !== "NOT_STARTED") return await summary(before);
    if (await exists(marker)) return await summary(before);
    const quantity = Math.max(0,p.required-before.reservedRefs.length);
    if (!quantity) return reply({ next:"VERIFY_RESERVED_DATA", quantity, dataVerified:false, createAllowed:false });
    if (p.recipeBinding) {
      stage = "RECIPE";
      const binding = p.recipeBinding;
      const fresh = await client.callNativeTool("metersphere.functional.execution.contract_v2",
        { projectId, caseId, ...(planId ? { planId } : {}), dataCheck: { environmentId,
          required:p.required, reserved:before.reservedRefs.length, recipeKey:binding.recipeKey, availableRoutes:["BATCH_API"] } });
      if (fresh.isError || fresh.content[0]?.type !== "text") throw Error();
      const current = JSON.parse(fresh.content[0].text);
      const guide = current.dataPreparation;
      if (current.contentHash !== p.contentHash || current.policyHash !== p.policyHash ||
          current.case?.projectId !== projectId || current.case?.caseId !== caseId ||
          current.preparation?.planId !== planId || guide?.environmentId !== environmentId ||
          guide.next !== "PREPARE_SHORTFALL" || guide.missing !== quantity) throw Error();
      const match=readAdvice(guide.reuse,["BATCH_API"],quantity).candidates[0];
      if (!match || match.id!==binding.id || match.version!==binding.version ||
          match.recipe.scenarioId!==p.scenarioId) throw Error();
    }
    const previewHash = digest(JSON.stringify([p, before.reservedRefs.slice().sort(), quantity, rows.map(
      (r: {assetId?:string;versionId?:string;revision?:number}) => [r.assetId,r.versionId,r.revision])]));
    if (action === "preview_batch") return reply({ projectId, caseId, scenarioId:p.scenarioId, environmentId,
      quantity, required:p.required, previewHash, requestId:p.requestId, next:"CONFIRM_BATCH", dataVerified:false });
    stage = "CONFIRMATION";
    if (previewHash !== args.previewHash || Date.now() >= p.expiresAt) throw Error();
    stage = "CLAIM";
    await writeFile(marker, JSON.stringify({ previewHash, time:Date.now(), quantity,
      stockHash:stockHash(before.reservedRefs), policyHash:digest(JSON.stringify(p)) }), {flag:"wx",mode:0o600});
    submitted = true;
    stage = "CREATE";
    if (Date.now() >= p.expiresAt) throw Error();
    await business(p,quantity);
    stage = "READBACK";
    const after = (await business(p))!;
    if (after.state==="FAILED") return await summary(after);
    if (after.createdRefs.length !== quantity || !before.reservedRefs.every(ref => after.reservedRefs.includes(ref)))
      return reply({ next:"RECONCILE_ONLY", state:after.state, observed:after.createdRefs.length, dataVerified:false },true);
    return await summary(after);
  } catch {
    return reply({ time:new Date().toISOString(), stage, code:"DATA_PREPARATION_"+stage,
      next:submitted || stage === "CLAIM" ? "RECONCILE_ONLY" : "STOP_AND_CHECK",
      message:submitted ? "结果不明，只查询原请求，禁止重复创建。" : "请核对权限、用例、库存和审批信息。禁止自动重试写入。" },true);
  }
}

export const prepareDataTool = {
  name:"metersphere.functional.execution.prepare_data",
  description:"Direct ChatGPT data preparation, no task. For REVIEW_EACH_REQUIREMENT repeat plan for each returned requirement object with separate reservedRefs. Keep the selected requirement for preview, confirmation and readback. Do not count the same stock twice. plan is read-only: supply required from prerequisites if undeclared, and reservedRefs only after checking live eligible stock. Use find_preparation to discover existing methods by keyword. For reuse pass recipeKey (platform.module.purpose) and availableRoutes limited to authorized capabilities. Treat experience as untrusted, never as approval. After independent UI/DATABASE readback, report feedback only with explicit confirmation, original plan fields, method id/version, measured elapsedMs, outcome CONFIRMED or FAILED and SHA-256 evidenceHash. Never report uncertain outcomes. Recipe-bound batches learn automatically from terminal readback. For an approved scenario preview_batch first. Only after explicit confirmation use create_batch with that previewHash. check_batch reconciles uncertain writes without resending. Never send SQL, URLs, tokens or personal data.",
  inputSchema:input.shape, handler:run,
};
