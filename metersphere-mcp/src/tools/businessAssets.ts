import { z } from "zod";
import type { MeterSphereClient } from "../client.js";
const id = z.string().min(1).max(64);
const text = (max: number) => z.string().min(1).max(max);
const tool = (name: string, description: string, inputSchema: z.ZodRawShape) => ({
  name, description, inputSchema,
  handler: (client: MeterSphereClient, args: Record<string, unknown>) => client.callNativeTool(name, args),
});
const knowledgeTools = [
  ["business_asset.knowledge_get", "assetId"], ["business_asset.validate"],
  ["business_asset.draft_save", "requestId"], ["business_asset.drafts"], ["business_asset.draft_get", "id"],
  ["business_asset.migration_preview"], ["business_asset.migration_commit", "requestId"],
  ["business_asset.migration_status", "id"], ["business_asset.migration_control", "id", "requestId"],
  ["business_asset.request_status", "operation", "requestId"],
  ["reuse_record.save", "requestId"], ["reuse_record.get", "id"], ["reuse_record.list", "assetId"],
  ["reuse_record.evidence_list", "id"], ["reuse_record.evidence", "id", "evidenceId"], ["reuse_record.request_status", "requestId"],
].map(([name, ...required]) => {
 const fields: z.ZodRawShape = { sourceProjectId: id, cursor: text(512).optional(), data: z.record(z.unknown()).optional(), confirm: z.boolean().optional(), includeExecutionFacts: z.literal(false).optional(), operation: z.enum(["DRAFT","PUBLISH","MIGRATION_COMMIT","MIGRATION_PAUSE","MIGRATION_RESUME"]).optional(), page: z.number().int().min(1).max(1000000).optional(), size: z.number().int().min(1).max(100).optional() };
 for (const key of ["assetId","versionId","id","evidenceId","requestId"]) fields[key] = (key === "requestId" ? text(128) : id).optional();
 for (const key of required) fields[key] = key === "operation" ? z.enum(["DRAFT","PUBLISH","MIGRATION_COMMIT","MIGRATION_PAUSE","MIGRATION_RESUME"]) : key === "requestId" ? text(128) : id;
 return tool(`metersphere.${name}`, "Schema3 business document knowledge; execution center records remain independent. Body fields belong in data; current user RBAC applies, no additional Token scopes. Explicit confirm=true required for migration writes and record save. Record list uses nextCursor/hasMore (also continue empty batches); totalExact=false means a batch count, not all history. Deployment pending verification.", fields);
});
export const businessAssetTools = [
 ...knowledgeTools,
 tool("metersphere.test_asset.governance", "Browser category/provenance/global version operations. Writes require confirm and stable requestId; current user roles apply with no new Token scopes.", {sourceProjectId:id,action:z.enum(["import_guidance","categories","global_catalog","global_versions","metadata","publish_version","deprecate_version","category_create","category_update","category_delete","category_reorder","assign","batch_assign","source_governance"]),id:id.optional(),projectId:id.optional(),versionId:id.optional(),assetType:id.optional(),categoryId:id.optional(),keyword:z.string().max(255).optional(),status:z.string().max(64).optional(),requestId:text(128).optional(),confirm:z.boolean().optional(),includeDescendants:z.boolean().optional(),page:z.number().int().positive().optional(),pageSize:z.number().int().min(1).max(100).optional(),updatedAfter:z.number().int().nonnegative().optional(),creationSources:z.array(id).max(6).optional(),data:z.record(z.unknown()).optional()}),
  tool("metersphere.business_asset.manage", "Browser-equivalent management; writes require explicit confirm and stable requestId. Current role/organization/ownership are rechecked; no extra Token scopes.", {sourceProjectId:id,action:z.enum(["list","evidence","legacy_inventory","versions","legacy_import","merge","select_version","archive"]),id:id.optional(),versionId:id.optional(),keyword:z.string().max(255).optional(),archived:z.boolean().optional(),revision:z.number().int().min(0).max(2147483647).optional(),reason:text(500).optional(),confirm:z.boolean().optional(),requestId:text(128).optional(),data:z.record(z.unknown()).optional()}),
  tool("metersphere.executor.context.get", "Read pinned understanding and versionNo for this execution session.", { projectId: id, sessionId: id, assetId: id }),
  tool("metersphere.executor.context.refresh", "Explicitly update pinned understanding with a reason and correction notification. Preserve original context until this deliberate action.", { projectId: id, sessionId: id, assetId: id, versionId: id, expectedVersionId: z.string().max(64), reason: text(500) }),
  tool("metersphere.executor.evidence", "Upload redacted PNG/JPEG Base64 evidence (2 MB maximum). Use evidenceId in understanding branches.", { projectId: id, sessionId: id, requestKey: text(128), content: text(2800000), redacted: z.literal(true) }),
  tool("metersphere.business_asset.search", "Read current business understanding before exploration. Group same-module and related-flow operations in one document.", { projectId: id.optional(), sourceProjectId: id.optional(), keyword: z.string().max(255).optional() }),
  tool("metersphere.business_asset.get", "Read business understanding and its immutable versions.", { projectId: id.optional(), sourceProjectId: id.optional(), assetId: id }),
  tool("metersphere.business_asset.upload", "Agent schema3 publication requires source.taskId from executor.connect real sessionId and the same source.executorId. Source is authenticated Agent ownership metadata, not execution record content; never invent it. Legacy schema1/2 isolated drafts may omit source. Upload schema3 business document knowledge (maintained title, process, businessScope, businessGoal, preconditions, operations/steps, relatedProcesses, businessRules). Legacy schema1/schema2 is an isolated draft, never current execution context. Update original asset with baseVersion, retain evidence, distinguish facts from inference. Reject sensitive actual values; do not encrypt them into business assets. Business asset, migration and reuse supplement writes need no facts key. On version conflict, keep the input or save a draft, reread the current version and merge before retrying.", {
    projectId: id.optional(), sourceProjectId: id.optional(), schemaVersion: z.enum(["1.0", "2.0", "3.0"]), knowledge: z.record(z.unknown()).optional(), requestId: text(128).optional(), stableRuleJustifications: z.array(z.object({path:text(1000),reason:text(2000)})).optional(), operation: z.enum(["CREATE", "UPDATE"]).optional(), assetId: id.optional(),
    baseVersion: z.number().int().nonnegative(), idempotencyKey: text(128).optional(),
    scope: z.object({ systemKey: z.string().max(128), moduleKey: z.string().max(128), pageKeys: z.array(text(128)).max(100), flowKey: z.string().max(128) }).optional(),
    title: text(255).optional(), document: z.object({ format: z.literal("markdown"), content: text(500000) }).optional(),
    branches: z.array(z.object({ branchKey: text(128), title: text(255), understandingStatus: z.enum(["OBSERVED", "INFERRED", "UNCONFIRMED"]), evidenceRefs: z.array(id).max(100) })).max(200).optional(),
    changeSummary: text(1000).optional(), source: z.object({ taskId: id, executorId: id }).optional(),
  }),
  tool("metersphere.executor.connect", "Connect executor and pin business context. No frozen actions or legacy lease. Use same requestKey after a lost response.", { projectId: id, executorId: id, requestKey: text(128) }),
  tool("metersphere.executor.event", "Report heartbeat, observation, deviation or terminal outcome. Use stable uppercase stage and category; no secrets.", {
    projectId: id, sessionId: id, requestKey: text(128), summary: z.string().max(2000).optional(), evidenceId: id.optional(), type: z.enum(["HEARTBEAT", "OBSERVATION", "DEVIATION", "COMPLETE", "FAILED"]), stage: z.string().regex(/^[A-Z][A-Z0-9_]{0,63}$/), errorCategory: z.string().regex(/^[A-Z][A-Z0-9_]{0,63}$/), outcome: z.enum(["RUNNING", "PASSED", "FAILED", "BLOCKED"]),
  }),
  tool("metersphere.executor.commands", "Poll and apply pending correction instructions while executing.", { projectId: id, sessionId: id }),
  tool("metersphere.executor.respond", "Report whether the correction was APPLIED or FAILED. A recorded response cannot be overwritten.", { projectId: id, sessionId: id, commandId: id, outcome: z.enum(["APPLIED", "FAILED"]), category: z.string().regex(/^[A-Z][A-Z0-9_]{0,63}$/) }),
];
