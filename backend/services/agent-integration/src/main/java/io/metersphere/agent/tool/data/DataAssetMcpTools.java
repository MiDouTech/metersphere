package io.metersphere.agent.tool.data;

import io.metersphere.agent.service.*;
import io.metersphere.agent.tool.*;
import java.util.*;
import org.springframework.context.annotation.*;

@Configuration
public class DataAssetMcpTools {
  static final int MAX_BASE64 = 4 * ((DataAssetLimits.MAX_BYTES + 2) / 3);
  static byte[] decodeUpload(String encoded) {
    if(encoded.length()>MAX_BASE64)throw new io.metersphere.sdk.exception.MSException("测试数据工具参数无效");
    return Base64.getDecoder().decode(encoded);
  }
  @jakarta.annotation.Resource private PlanRequirementService planRequirements;
  @jakarta.annotation.Resource private DataAssetRecordService records;
  @jakarta.annotation.Resource private DataAssetSourceGovernanceService sourceGovernance;
  @jakarta.annotation.Resource private DataAssetLegacyAutoService legacyAuto;
  @jakarta.annotation.Resource private GlobalAssetAccess globalAccess;
  @jakarta.annotation.Resource private DataAssetPublicationService publication;
  @Bean
  public AgentMcpToolHandler dataAssetManage(
      DataAssetService service,
      DataAssetBatchService batches,
      DataAssetParseJobService parseJobs,
      DataAssetLegacyService legacy) {
    var fields = new LinkedHashMap<String, Object>();
    fields.put("planId", AgentMcpToolSchemas.string(1, 64));
    fields.put("sourceProjectId", AgentMcpToolSchemas.string(1, 64));
    fields.put(
        "action",
        AgentMcpToolSchemas.enumString(
            List.of(
                "plan_requirements", "list",
                "detail",
                "content",
                "versions",
                "create",
                "update",
                "delete",
                "batch",
                "job",
                "retry_job",
                "upload",
                "replace_upload",
                "download",
                "legacy_import",
                "publish", "limits", "categories", "preview_upload", "reuse_preview", "legacy_auto_status", "legacy_auto_run", "system_items", "restore_system_item", "legacy_inventory", "records", "copy_records", "mark_records_used")));
    fields.put("confirm", Map.of("type","boolean"));
    fields.put("retryFailed", Map.of("type","boolean"));
    fields.put("headerMode", AgentMcpToolSchemas.enumString(List.of("FIRST_ROW", "NONE")));
    fields.put("fileName", AgentMcpToolSchemas.string(1, 255));
    fields.put("name", AgentMcpToolSchemas.string(1, 255));
    fields.put("requestId", AgentMcpToolSchemas.string(1, 128));
    fields.put("base64", AgentMcpToolSchemas.string(0, MAX_BASE64));
    fields.put(
        "offset", Map.of("type", "integer", "minimum", 0, "maximum", DataAssetLimits.MAX_BYTES));
    fields.put("chunkSize", Map.of("type", "integer", "minimum", 1, "maximum", 65536));
    fields.put("id", AgentMcpToolSchemas.string(1, 64));
    fields.put("ids",Map.of("type","array","minItems",1,"maxItems",100,"items",AgentMcpToolSchemas.string(1,64)));
    fields.put("versionId", AgentMcpToolSchemas.string(1, 64));
    fields.put("keyword", AgentMcpToolSchemas.string(0, 255));
    fields.put("admissionStatus",AgentMcpToolSchemas.enumString(List.of("ALL","REUSABLE","PENDING_CONFIRMATION","UNAVAILABLE","EXPIRED")));
    fields.put("categoryId", AgentMcpToolSchemas.string(0, 64));
    fields.put("page", Map.of("type", "integer", "minimum", 1));
    fields.put("pageSize", Map.of("type", "integer", "minimum", 1, "maximum", 100));
    fields.put("recordKeys", Map.of("type", "array", "minItems", 1, "maxItems", 100000, "items", AgentMcpToolSchemas.string(1, 80)));
    fields.put("data", Map.of("type", "object"));
    fields.put(
        "items",
        Map.of("type", "array", "minItems", 1, "maxItems", 100, "items", Map.of("type", "object")));
    fields.put("expectedRevision", Map.of("type", "integer", "minimum", 1));
    var schema = AgentMcpToolSchemas.object(fields, List.of("sourceProjectId", "action"));
    return new AgentMcpToolHandler() {
      public String name() {
        return "metersphere.data_asset.manage";
      }

      public String requiredScope() {
        return "USER_RBAC";
      }

      public String description() {
        return "Manage organization-global test data using linked user organization role"
            + " permissions. sourceProjectId selects Token-whitelisted organization context,"
            + " does not filter global contents. Before preparing test data, call read-only plan_requirements with sourceProjectId owning planId and page (1-100000, 30 rows each). Follow hasMore, compare revisions, versionId/currentVersionId, quantity and status. Treat non-REUSABLE as gaps. Never infer stock or reservation from eligibility. update/delete require expectedRevision."
            + " All mutation actions require a stable requestId (or HTTP Idempotency-Key); read actions do not. Full content editing is bounded to"
            + " 30MiB source files / 100000 rows (63MiB safe expanded content); use immutable versionId when reading historical data. No additional"
            + " Token scopes. list defaults to REUSABLE; explicitly select PENDING_CONFIRMATION or ALL for governance. reuse_preview with ids is read-only. create/update data.reuse carries purpose, usageInstructions, environmentRef, reuseConditions, cleanupStatus and optional status/validUntil. Read back detail and fixed-version content. Parse READY and archive DONE do not prove reuse eligibility; DECLARED never means independently verified.";
      }

      public Map<String, Object> inputSchema() {
        return schema;
      }

      public Map<String, Object> annotations() {
        return Map.of(
            "authorization",
            "USER_RBAC",
            "readOnlyHint",
            false,
            "destructiveHint",
            true,
            "idempotentHint",
            false,
            "openWorldHint",
            false);
      }

      public Object execute(Map<String, Object> args) {
        return DataAssetErrors.nativeBoundary(() -> executeInternal(args));
      }

      private Object executeInternal(Map<String, Object> args) {
        try {
          var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
          var compiled =
              com.github.fge.jsonschema.main.JsonSchemaFactory.byDefault()
                  .getJsonSchema(mapper.valueToTree(schema));
          if (!compiled.validateUnchecked(mapper.valueToTree(args)).isSuccess())
            throw new IllegalArgumentException();
        } catch (Exception e) {
          throw new io.metersphere.sdk.exception.MSException("测试数据工具参数无效");
        }
        String project = (String) args.get("sourceProjectId"),
            id = (String) args.get("id"),
            action = (String) args.get("action");
        if ("plan_requirements".equals(action)) {
          Number page = (Number) args.getOrDefault("page", 1);
          if (!Set.of("sourceProjectId", "action", "planId", "page").containsAll(args.keySet())
              || !(args.get("planId") instanceof String plan)
              || page.doubleValue() > 100000) {
            throw new BusinessGovernanceException("PLAN_REQUIREMENT_INVALID", "请核对项目、计划及页码");
          }
          return planRequirements.list(project, plan, page.intValue());
        }
        if (args.containsKey("planId"))
          throw new io.metersphere.sdk.exception.MSException("测试数据工具参数无效");
        if (!Set.of("list", "create", "batch", "upload", "legacy_inventory", "limits", "categories", "preview_upload", "reuse_preview", "legacy_auto_status", "legacy_auto_run", "system_items").contains(action)
            && (id == null || id.isBlank()))
          throw new io.metersphere.sdk.exception.MSException("请选择数据资产");
        return switch (action) {
          case "reuse_preview" -> service.reusePreview(project,(List<String>)args.get("ids"));
          case "list" ->
              service.list(
                  project,
                  Objects.toString(args.get("keyword"), ""),
                  Objects.toString(args.get("categoryId"), ""),
                  ((Number) args.getOrDefault("page", 1)).intValue(),
                  ((Number) args.getOrDefault("pageSize", 20)).intValue(),Objects.toString(args.getOrDefault("admissionStatus","REUSABLE")));
          case "batch" -> batches.submit(project, (List<Map<String, Object>>) args.get("items"), (String) args.get("requestId"));
          case "job" ->
              parseJobs.exists(id) ? parseJobs.get(project, id) : batches.get(project, id);
          case "retry_job" ->
              parseJobs.exists(id) ? parseJobs.retry(project, id) : batches.retry(project, id);
          case "upload", "replace_upload" -> {
            if (!(args.get("base64") instanceof String encoded)
                || !(args.get("fileName") instanceof String filename)
                || !(args.get("requestId") instanceof String requestId))
              throw new io.metersphere.sdk.exception.MSException("上传需要文件名、幂等标识及Base64内容");
            byte[] bytes;
            try {
              bytes = decodeUpload(encoded);
            } catch (IllegalArgumentException e) {
              throw new io.metersphere.sdk.exception.MSException("文件编码无效");
            }
            if ("replace_upload".equals(action)) {
              if (!(args.get("expectedRevision") instanceof Number revision))
                throw new io.metersphere.sdk.exception.MSException("替换文件需要当前版本号");
              yield parseJobs.replace(project, id, revision.intValue(), bytes, filename, requestId, (String) args.getOrDefault("headerMode", "NONE"));
            }
            yield parseJobs.upload(
                project,
                bytes,
                filename,
                (String) args.get("name"),
                (String) args.get("categoryId"),
                requestId, (String) args.getOrDefault("headerMode", "NONE"));
          }
          case "download" -> {
            byte[] bytes = service.file(project, id, (String) args.get("versionId"));
            int offset = ((Number) args.getOrDefault("offset", 0)).intValue(),
                size = ((Number) args.getOrDefault("chunkSize", 65536)).intValue();
            if (offset > bytes.length)
              throw new io.metersphere.sdk.exception.MSException("下载偏移超过文件长度");
            int end = Math.min(offset + size, bytes.length);
            yield Map.of(
                "base64",
                Base64.getEncoder().encodeToString(Arrays.copyOfRange(bytes, offset, end)),
                "offset",
                offset,
                "nextOffset",
                end,
                "total",
                bytes.length,
                "complete",
                end == bytes.length,
                "sha256",
                org.apache.commons.codec.digest.DigestUtils.sha256Hex(bytes));
          }
          case "limits" -> {globalAccess.context(project);yield Map.of("maxBytes",DataAssetLimits.MAX_BYTES,"maxRows",DataAssetLimits.MAX_ROWS,"formats",List.of("CSV","JSON","TXT","XLS","XLSX"));}
          case "categories" -> service.categories(project);
          case "publish" -> {if(!Boolean.TRUE.equals(args.get("confirm")))throw new io.metersphere.sdk.exception.MSException("操作需要明确确认");yield publication.publish(project,id,(String)args.get("versionId"));}
          case "system_items" -> sourceGovernance.list(project,((Number)args.getOrDefault("page",1)).intValue(),((Number)args.getOrDefault("pageSize",20)).intValue());
          case "restore_system_item" -> {
            if(!Boolean.TRUE.equals(args.get("confirm")))throw new io.metersphere.sdk.exception.MSException("操作需要明确确认");
            yield sourceGovernance.restore(project,id,args);
          }
          case "legacy_auto_status" -> legacyAuto.status(project);
          case "legacy_auto_run" -> {
            if(!Boolean.TRUE.equals(args.get("confirm")))throw new io.metersphere.sdk.exception.MSException("操作需要明确确认");
            yield legacyAuto.run(project,Boolean.TRUE.equals(args.get("retryFailed")));
          }
          case "preview_upload" -> {
            globalAccess.authorize(project,"TEST_DATA_ASSET:READ+UPDATE");
            if(!(args.get("base64") instanceof String encoded)||!(args.get("fileName") instanceof String filename))throw new io.metersphere.sdk.exception.MSException("请提供文件名及Base64内容");
            yield parseJobs.preview(project,decodeUpload(encoded),filename,(String)args.getOrDefault("headerMode","NONE"));
          }
          case "legacy_import" -> legacy.importFile(project, id);
          case "legacy_inventory" -> legacy.inventory(project);
          case "detail" -> service.detail(project, id);
          case "records" -> records.page(project,id,(String)args.get("versionId"), ((Number)args.getOrDefault("page",1)).intValue(),((Number)args.getOrDefault("pageSize",100)).intValue());
          case "copy_records" -> records.copy(project,id,(String)args.get("versionId"),(List<String>)args.get("recordKeys"));
          case "mark_records_used" -> records.used(project,id,(String)args.get("versionId"),(List<String>)args.get("recordKeys"),(String)args.get("requestId"));
          case "content" -> service.content(project, id, (String) args.get("versionId"));
          case "versions" -> service.versions(project, id);
          case "create", "update" -> {
            if (!(args.get("data") instanceof Map<?, ?>))
              throw new io.metersphere.sdk.exception.MSException("请提供完整数据参数");
            var data = new LinkedHashMap<String, Object>((Map<String, Object>) args.get("data"));
            for (String field : List.of("expectedRevision", "requestId"))
              if (args.containsKey(field)) {
                Object outer = args.get(field), inner = data.get(field);
                boolean same =
                    outer instanceof Number left && inner instanceof Number right
                        ? new java.math.BigDecimal(left.toString())
                                .compareTo(new java.math.BigDecimal(right.toString()))
                            == 0
                        : Objects.equals(outer, inner);
                if (data.containsKey(field) && !same)
                  throw new io.metersphere.sdk.exception.MSException("外层与数据内的版本号或请求标识不一致");
                data.put(field, outer);
              }
            yield service.save(project, "create".equals(action) ? null : id, data);
          }
          case "delete" -> {
            if (!(args.get("expectedRevision") instanceof Number n))
              throw new io.metersphere.sdk.exception.MSException("删除需要当前版本号");
            service.delete(project, id, n.intValue());
            yield Map.of("deleted", true);
          }
          default -> throw new io.metersphere.sdk.exception.MSException("未知操作");
        };
      }
    };
  }
}
