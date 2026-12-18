import { z } from "zod";
import type { MeterSphereClient } from "./client.js";

type Reply = Awaited<ReturnType<MeterSphereClient["callNativeTool"]>>;
function payload(reply: Reply) {
  const first = reply.content?.[0];
  if (reply.isError || first?.type !== "text") return;
  try {
    const value = JSON.parse(first.text);
    return value?.data ?? value;
  } catch { return; }
}
function append(reply: Reply, localExecutionHint: unknown): Reply {
  return { ...reply, content: [...reply.content, { type: "text", text: JSON.stringify({ localExecutionHint }) }] };
}

const id = z.string().min(1).max(64);
const candidates = z.object({ list: z.array(z.object({ id, catalogId: id })).max(100) });
const detail = z.object({
  id, caseEditType: z.enum(["STEP", "TEXT"]), prerequisite: z.string().nullish(),
  textDescription: z.string().nullish(), expectedResult: z.string().nullish(), steps: z.string().nullish(),
});
export const previewCount = z.number().int().min(1).max(3);
const tool = "metersphere.case_asset.manage";

export async function caseAssetRequest(client: MeterSphereClient, args: Record<string, unknown>): Promise<Reply> {
  if (args.previewCount === undefined) return client.callNativeTool(tool, args);
  const { previewCount: count, ...query } = args;
  const limit = previewCount.safeParse(count);
  if (query.action !== "reuse_search" || !limit.success) {
    return { isError: true, content: [{ type: "text", text: JSON.stringify({
      code: "PREVIEW_INVALID", message: "仅在检索复用用例时可预览前 1 至 3 条。",
    }) }] };
  }
  const result = await client.callNativeTool(tool, query);
  const rows = candidates.safeParse(payload(result));
  if (!rows.success || !rows.data.list.length) return result;
  const previews = [];
  for (const row of rows.data.list.slice(0, limit.data)) {
    const reply = await client.callNativeTool(tool, { action: "case_detail", sourceProjectId: query.sourceProjectId, ...row });
    if (reply.isError) return reply;
    const parsed = detail.safeParse(payload(reply));
    if (!parsed.success || parsed.data.id !== row.id) {
      previews.push({ ...row, next: "RECHECK_SOURCE" });
      continue;
    }
    const source = parsed.data;
    const fields = [source.prerequisite, source.caseEditType === "STEP" ? source.steps : source.textDescription, source.expectedResult];
    const truncated = fields.some(text => (text?.length ?? 0) > 640);
    const [prerequisite, body, expectedResult] = fields.map(text => text?.slice(0, 640));
    previews.push({ ...row, caseEditType: source.caseEditType, prerequisite, body, expectedResult, truncated,
      next: truncated || !body?.trim() || (source.caseEditType === "TEXT" && !expectedResult?.trim())
        ? "RECHECK_SOURCE" : "COMPARE_WITH_NEW_REQUIREMENTS" });
  }
  return append(result, { previews });
}

const requirements = z.object({ hasMore: z.boolean(), items: z.array(z.object({
  status: z.string(), assetId: id.nullish(), versionId: id.nullish(), currentVersionId: id.nullish(),
  quantity: z.number().int().nullish(), revision: z.union([z.number().int(), z.string()]).nullish(),
  declaredRevision: z.union([z.number().int(), z.string()]).nullish(),
})).max(30) });
export async function dataAssetRequest(client: MeterSphereClient, args: Record<string, unknown>): Promise<Reply> {
  const reply = await client.callNativeTool("metersphere.data_asset.manage", args);
  if (args.action !== "plan_requirements") return reply;
  const hints = requirementHints(payload(reply));
  return hints ? append(reply, hints) : reply;
}

export function requirementHints(data: unknown) {
  const page = requirements.safeParse(data);
  if (!page.success) return;
  // Refer to rows in this page, without duplicating potentially sensitive names or record contents.
  const byAction: Record<string, number[]> = {};
  page.data.items.forEach((row, index) => {
    let next = "RECHECK_DATA_BINDING";
    if (row.status === "UNDECLARED") next = "CHECK_PREREQUISITE_WITHOUT_ASSUMING_DATA";
    else if (row.status === "STALE_CASE") next = "REVIEW_UPDATED_CASE";
    else if (row.status === "STALE_VERSION") next = "REVIEW_DATA_VERSION";
    else if (row.status === "REUSABLE" && row.assetId && row.versionId && row.versionId === row.currentVersionId &&
        row.revision != null && String(row.revision) === String(row.declaredRevision) && (row.quantity ?? 0) > 0)
      next = "VERIFY_ENVIRONMENT_STOCK_AND_RESERVATION";
    (byAction[next] ??= []).push(index + 1);
  });
  return { pageRowsOneBased: byAction, hasMore: page.data.hasMore, dataVerified: false };
}