import { z } from "zod";
import type { MeterSphereClient } from "../client.js";
const id = z.string().min(1).max(64);
export const dataAssetTools = [{
  name: "metersphere.data_asset.manage",
  description: "Manage organization-global test data through the native service. sourceProjectId selects authorized organization context and Token whitelist, never content scope. All mutation actions require a stable requestId; read actions do not. Update/delete require expectedRevision. 30MiB files, 100000 rows, 63MiB safe expanded content. Downloads return bounded Base64 chunks. No new Token scopes.",
  inputSchema: {
    sourceProjectId: id,
    action: z.enum(["list", "detail", "content", "versions", "create", "update", "delete", "batch", "job", "retry_job", "upload", "replace_upload", "download", "publish", "limits", "categories", "preview_upload", "legacy_auto_status", "legacy_auto_run", "system_items", "restore_system_item", "legacy_inventory", "legacy_import", "records", "copy_records", "mark_records_used"]),
    recordKeys: z.array(z.string().min(1).max(80)).min(1).max(100000).optional(),
    id: id.optional(), versionId: id.optional(), requestId: z.string().min(1).max(128).optional(),
    confirm: z.boolean().optional(), retryFailed: z.boolean().optional(),
    headerMode: z.enum(["FIRST_ROW", "NONE"]).optional(),
    name: z.string().min(1).max(255).optional(), fileName: z.string().min(1).max(255).optional(),
    base64: z.string().max(41943040).optional(), offset: z.number().int().nonnegative().optional(), chunkSize: z.number().int().min(1).max(65536).optional(),
    keyword: z.string().max(255).optional(), categoryId: z.string().max(64).optional(),
    page: z.number().int().min(1).optional(), pageSize: z.number().int().min(1).max(100).optional(),
    data: z.record(z.unknown()).optional(), items: z.array(z.record(z.unknown())).max(100).optional(), expectedRevision: z.number().int().min(1).optional(),
  },
  handler: (client: MeterSphereClient, args: Record<string, unknown>) => client.callNativeTool("metersphere.data_asset.manage", args),
}];
