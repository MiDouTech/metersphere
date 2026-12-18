import { z } from "zod";
import { dataAssetRequest } from "../assetHints.js";
const id = z.string().min(1).max(64);
export const dataAssetTools = [{
  name: "metersphere.data_asset.manage",
  description: "Manage organization-global test data through the native service. sourceProjectId selects authorized organization context and Token whitelist, without filtering global contents. Before preparing test data, call read-only plan_requirements with sourceProjectId owning planId and page (1-100000, 30 rows each). Follow hasMore, compare revisions, versionId/currentVersionId, quantity and status. Treat non-REUSABLE as gaps. Never infer stock or reservation from eligibility. list defaults to REUSABLE; use PENDING_CONFIRMATION/ALL for governance. reuse_preview with ids is read-only. create/update data.reuse contains purpose, usageInstructions, environmentRef, reuseConditions, cleanupStatus and optional status/validUntil. Verify returned eligibility and fixed-version metadata; READY/DONE do not prove reusability and declarations are not independent verification. All mutations require a stable requestId and update/delete require expectedRevision. 30MiB files, 100000 rows, 63MiB safe expanded content. No new Token scopes.",
  inputSchema: {
    sourceProjectId: id, planId: id.optional(),
    action: z.enum(["plan_requirements", "list", "detail", "content", "versions", "create", "update", "delete", "batch", "job", "retry_job", "upload", "replace_upload", "download", "publish", "limits", "categories", "preview_upload", "reuse_preview", "legacy_auto_status", "legacy_auto_run", "system_items", "restore_system_item", "legacy_inventory", "legacy_import", "records", "copy_records", "mark_records_used"]),
    ids: z.array(id).min(1).max(100).optional(),
    recordKeys: z.array(z.string().min(1).max(80)).min(1).max(100000).optional(),
    id: id.optional(), versionId: id.optional(), requestId: z.string().min(1).max(128).optional(),
    confirm: z.boolean().optional(), retryFailed: z.boolean().optional(),
    headerMode: z.enum(["FIRST_ROW", "NONE"]).optional(),
    name: z.string().min(1).max(255).optional(), fileName: z.string().min(1).max(255).optional(),
    base64: z.string().max(41943040).optional(), offset: z.number().int().nonnegative().optional(), chunkSize: z.number().int().min(1).max(65536).optional(),
    keyword: z.string().max(255).optional(), categoryId: z.string().max(64).optional(),
    admissionStatus: z.enum(["ALL", "REUSABLE", "PENDING_CONFIRMATION", "UNAVAILABLE", "EXPIRED"]).optional(),
    page: z.number().int().min(1).optional(), pageSize: z.number().int().min(1).max(100).optional(),
    data: z.record(z.unknown()).optional(), items: z.array(z.record(z.unknown())).max(100).optional(), expectedRevision: z.number().int().min(1).optional(),
  },
  handler: dataAssetRequest,
}];
