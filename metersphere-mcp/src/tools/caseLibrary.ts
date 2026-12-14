import { z } from "zod";
import type { MeterSphereClient } from "../client.js";
import { searchFunctionalCasesInputSchema } from "./searchFunctionalCases.js";

const id = z.string().min(1).max(128);
const requestId = z.string().regex(/^[A-Za-z0-9_.:-]{1,128}$/);
const resource = { projectId: id, caseId: id };
const moduleResource = { projectId: id, moduleId: id };
const version = z.number().int().nonnegative();
const tool = (name: string, description: string, inputSchema: z.ZodRawShape) => ({
  name, description, inputSchema,
  handler: (client: MeterSphereClient, args: Record<string, unknown>) => client.callNativeTool(name, args),
});

export const caseLibraryTools = [
  tool("metersphere.operation.get","Find personal execution upload/submit state after a lost response. NOT_FOUND does not prove no execution; reuse the original requestId.",{...resource,requestId,toolName:z.enum(["metersphere.functional.execution.evidence.upload","metersphere.functional.execution.submit","metersphere.functional.execution.evidence.import_url"])}),
  tool("metersphere.functional.attachment.import_url", "Download a public PNG/JPEG URL (max 5 MiB) and persist it in the case attachment area. Same requestId replays safely, even if the source expires.", { ...resource, url:z.string().url().max(8192), requestId, fileName:z.string().min(1).max(200).optional() }),
  tool("metersphere.bug.attachment.import_url", "Download a public PNG/JPEG URL (max 5 MiB) and persist it in the bug attachment area; requires current user bug update permission.", { projectId:id, bugId:id, url:z.string().url().max(8192), requestId, fileName:z.string().min(1).max(200).optional() }),
  tool("metersphere.functional.execution.evidence.import_url", "Stage PNG/JPEG evidence from a public URL (max 5 MiB). Requires current user case execution and evidence permissions. Visible only after execution.submit passes the existing gate.", { ...resource, url:z.string().url().max(8192), requestId, contentHash:z.string().length(64).optional(), stepNum:z.number().int().min(1).max(1000).optional(), purpose:z.enum(["BEFORE_STEP","AFTER_STEP"]).optional(), fileName:z.string().min(1).max(200).optional() }),
  tool("metersphere.functional.archive.prepare","Archive an ended TASK or accepted personal SUBMISSION into project documents. Separate status from test success. Requires current user project permissions; no new task/lease for personal submissions.",{projectId:id,sourceType:z.enum(["TASK","SUBMISSION","EXTERNAL_SESSION"]),sourceId:id}),
  tool("metersphere.functional.archive.get","Read archive status and document/dataset references. PENDING/FAILED is not a completed archive.",{projectId:id,archiveId:id}),
  tool("metersphere.functional.archive.retry","Retry failed archival without rerunning the test or changing its result.",{projectId:id,archiveId:id}),
  tool("metersphere.functional.archive.data","Submit reusable business data with dataset.name (Chinese), summary, purpose, environmentRef, usageInstructions and records. Each record needs recordKey, name, sourceObjectId, reusePurpose, reuseConditions, cleanupStatus=RETAINED and values. Legacy records-only submissions remain pending confirmation and do not create reusable datasets. Execution logs and cleaned or one-time objects must not be submitted. Agent declarations are not independent verification.",{projectId:id,archiveId:id,dataset:z.record(z.unknown()).optional(),records:z.array(z.record(z.unknown())).min(1).max(500).optional()}),
  tool("metersphere.functional.import.precheck", "Freeze a base64-encoded Excel/XMind import before committing. Maximum 10000 logical cases/50 MiB, expires in 24h. Requires the current user role permission for case import; cover defaults false. Inspect per-item report, then use import.commit.", { projectId:id, versionId:id.optional(), moduleId:id.optional(), cover:z.boolean().optional(), requestId:z.string().regex(/^[A-Za-z0-9_.:-]{1,128}$/), fileName:z.string().min(1).max(255), base64:z.string().min(1).max(69905068) }),
  tool("metersphere.functional.import.get","Read durable import state and paginated item results; PENDING is not success.",{jobId:id,current:z.number().int().positive().optional(),pageSize:z.number().int().min(1).max(100).optional()}),
  tool("metersphere.functional.import.followup.options","List explicitly linked plan/review groups for this import.",{jobId:id}),
  tool("metersphere.functional.import.followup.retry","Retry frozen plan/review followup without importing successful rows again.",{jobId:id}),
  ...["commit","stop","retry"].map(action=>tool(`metersphere.functional.import.${action}`,`Import ${action}: same jobId safely replays; successful items are never reimported. Stop preserves completed writes. Retry uses the frozen file and versions.`,{jobId:id,...(action==="commit"?{followup:z.object({policy:z.enum(["CREATE_NEW_PAIR","APPEND_EXISTING","IMPORT_ONLY"]),targetGroupId:id.optional(),expectedGroupRevision:z.number().int().positive().optional(),planName:z.string().min(1).max(255).optional(),reviewName:z.string().min(1).max(255).optional(),reviewers:z.array(id).min(1).max(100).optional(),reviewPassRule:z.enum(["SINGLE","MULTIPLE"]).optional()}).strict().optional()}: {})})),
  tool("metersphere.functional.case.delete_preview", "Preview explicit case versions and active tasks. Return confirmationPath for the user to choose cancel/wait/stop/delete. Never replace the user's choice with confirm=true. Requires the linked user's current deletion permission and the original confirmation.", {
    projectId: id, caseIds: z.array(id).min(1).max(100), versionScope: z.enum(["CURRENT","ALL"]).optional(),
  }),
  tool("metersphere.functional.case.delete", "Continue a user's approved deletion preview. Pending/waiting results are not deletion success; retry the same previewId. Does not permanently erase cases.", { previewId: id }),
  tool("metersphere.functional.case.batch_delete", "Continue the exact target set in a user-approved deletion preview; no filter expansion.", { previewId: id }),
  tool("metersphere.functional.trash.list", "Page authorized deleted case versions including updateTime for restore.", {projectId: id, current: z.number().int().positive().optional(), pageSize: z.number().int().min(1).max(100).optional()}),
  tool("metersphere.functional.case.restore", "Restore explicit case versions; CURRENT default, ALL explicit. Supply a valid moduleId if the former directory is gone. Never restarts execution. Requires the linked user's current restoration permission.", {
    ...resource, expectedUpdateTime: version, moduleId: id.optional(), versionScope: z.enum(["CURRENT","ALL"]).optional(), requestId,
  }),
  tool("metersphere.functional.attachment.upload.prepare", "Prepare an ordinary case attachment, bound to project/purpose/SHA-256 for 15 minutes. Max 5 MiB. Does not associate it with a case.", {
    projectId: id, purpose: z.enum(["CASE_DETAIL", "CASE_COMMENT"]), fileName: z.string().min(1).max(200),
    contentType: z.string().min(1).max(128), size: z.number().int().min(1).max(5242880), sha256: z.string().regex(/^[a-fA-F0-9]{64}$/), requestId,
  }),
  tool("metersphere.functional.attachment.upload.complete", "Complete a prepared ordinary attachment upload with base64 content. Returns a temporary attachmentId for attachment.attach/comment.create; max 5 MiB.", { uploadId: id, fileName: z.string().min(1).max(200), contentType: z.string().min(1).max(128), base64: z.string().min(1).max(6990508) }),
  tool("metersphere.functional.snapshot.create", "Freeze a complete case-library query for 15 minutes (10000 cases/50 MiB). Returns first page and snapshotId. Ordinary search remains live.", {
    query: z.object(searchFunctionalCasesInputSchema).strict(),
  }),
  tool("metersphere.functional.snapshot.page", "Page frozen contents with current authorization. Deleted or inaccessible scope requires rebuilding the snapshot.", {
    snapshotId: id, current: z.number().int().positive().optional(), pageSize: z.number().int().min(1).max(100).optional(),
  }),
  tool("metersphere.functional.snapshot.release", "Release your temporary extraction snapshot without deleting cases.", { snapshotId: id }),
  tool("metersphere.functional.execution.contract", "Read case steps, contentHash and global policyHash. Structure-only direct execution: Agent reports SUCCESS/ERROR; no expected-text comparison. Original positions must all be covered; extra and repeated positions are retained.", resource),
  tool("metersphere.functional.execution.get", "Read step outcomes, evidence mapping and the frozen global policy of a submitted execution.", { ...resource, submissionId: id }),
  tool("metersphere.functional.execution.evidence.upload", "Stage base64-encoded PNG/JPEG case evidence (max 5 MiB): one image covers all steps; legacy hash/step fields are optional. Requires current user case execution and evidence permissions; published only after submit passes the gate.", { ...resource, contentHash: z.string().length(64).optional(), stepNum: z.number().int().min(1).max(1000).optional(), purpose: z.enum(["BEFORE_STEP", "AFTER_STEP"]).optional(), fileName: z.string().min(1).max(200), contentType: z.enum(["image/png", "image/jpeg"]), base64: z.string().min(1).max(6990508), requestId }),
  tool("metersphere.functional.execution.submit", "Validate original-step coverage and evidence structure; retain extra/repeated positions. Agent reports SUCCESS/ERROR without expected-text comparison or content review. Any ERROR makes the case ERROR. ACCEPTED/PUBLISHED means structure accepted, not execution verified. Same requestId retries safely.", {
    ...resource, sessionId: id.optional(), contentHash: z.string().length(64).optional(), policyHash: z.string().length(64).optional(), requestId, evidenceIds: z.array(id).min(1).max(10).optional(),
    steps: z.array(z.object({ stepNum: z.number().int().min(1).max(1000), actual: z.string().min(1).max(20000), result: z.enum(["SUCCESS", "ERROR"]), evidenceIds: z.array(id).max(10).optional() }).strict()).min(1).max(1000),
  }),
  tool("metersphere.functional.comment.update", "Edit your own comment text with version checking. Requires the current user role permission for comment editing; preserves replies and attachments.", {
    ...resource, commentId: id, content: z.string().min(1).max(20000), expectedUpdateTime: version, requestId,
  }),
  tool("metersphere.functional.comment.delete", "Delete a comment into a tombstone, preserving replies. Requires current author/moderator permissions and the current version; no separate Token feature grant.", {
    ...resource, commentId: id, expectedUpdateTime: version, requestId,
  }),
  tool("metersphere.functional.overview.get", "Read case plan/review relationships and personal progress.", resource),
  tool("metersphere.functional.versions.list", "Read authorized non-deleted case versions.", { ...resource, current: z.number().int().positive().optional(), pageSize: z.number().int().min(1).max(100).optional() }),
  tool("metersphere.functional.template.get", "Read the project case template and custom field constraints.", { projectId: id, templateId: id.optional() }),
  tool("metersphere.functional.history.list", "Read authorized case change history.", { ...resource, current: z.number().int().positive().optional(), pageSize: z.number().int().min(1).max(100).optional() }),
  tool("metersphere.functional.comments.list", "Page comments as {list,total,current,pageSize}. Default 10, maximum 100; roots include 10 replies and childTotal. Supply parentId to page replies. Deleted comments retain tombstones.", {
    caseId: id, projectId: id.optional(), parentId: id.optional(),
    current: z.number().int().min(1).max(2147483647).optional(), pageSize: z.number().int().min(1).max(100).optional(),
  }),
  tool("metersphere.functional.attachment.read","Read a published PNG/JPEG as MCP image content (max 5 MiB), including retained submission evidence.",{...resource,fileId:id,submissionId:id.optional()}),
  tool("metersphere.functional.attachments.list", "Read case attachment metadata. Execution artifacts are a separate resource.", resource),
  tool("metersphere.functional.case.update", "Update selected case fields using the current updateTime. For results use execution.contract → evidence.upload → execution.submit. After response loss query operation.get with the original requestId.", {
    ...resource, expectedUpdateTime: version, requestId, reason: z.string().max(2000).optional(),
    patch: z.object({ name: z.string().min(1).max(255).optional(), moduleId: z.string().nullable().optional(), prerequisite: z.string().nullable().optional(), description: z.string().nullable().optional(), tags: z.array(z.string()).nullable().optional(), steps: z.array(z.object({id:z.string().nullable().optional(),num:z.number().int().nullable().optional(),desc:z.string().nullable().optional(),expected:z.string().nullable().optional(),actualResult:z.string().nullable().optional(),executeResult:z.string().nullable().optional()}).strict()).nullable().optional(), customFields: z.record(z.unknown()).nullable().optional(), priority: z.string().nullable().optional() }).strict().refine(value => Object.keys(value).length > 0, "patch must not be empty"),
  }),
  tool("metersphere.functional.comment.create", "Create a comment/reply. uploadFileIds are temporary attachment IDs, not storage file IDs.", {
    ...resource, content: z.string().min(1).max(20000), requestId,
    event: z.enum(["COMMENT", "AT", "REPLY"]).optional(), parentId: id.optional(), replyUser: id.optional(), notifier: z.string().max(2000).optional(), uploadFileIds: z.array(id).max(10).optional(),
  }),
  tool("metersphere.functional.module.get", "Read module metadata including updateTime.", moduleResource),
  tool("metersphere.functional.module.update", "Rename a case module. Requires the linked user's current case management permission.", { ...moduleResource, name: z.string().min(1).max(255), expectedUpdateTime: version, requestId }),
  tool("metersphere.functional.module.move", "Move a module within its project. parentId=NONE is the project root. Requires the current user role permission for module editing.", { ...moduleResource, parentId: id, expectedUpdateTime: version, requestId }),
];
