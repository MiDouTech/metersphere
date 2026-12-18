package io.metersphere.agent.tool;
import io.metersphere.agent.service.AgentCaseAssociationService;
import io.metersphere.agent.service.ExecutionFlowDiagnostics;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.agent.dto.AgentBugCreateRequest;
import io.metersphere.agent.dto.AgentBugSearchRequest;
import io.metersphere.agent.dto.AgentBugUpdateRequest;
import io.metersphere.agent.dto.AgentCaseBatchCreateRequest;
import io.metersphere.agent.dto.AgentCaseCreateRequest;
import io.metersphere.agent.dto.AgentCaseReviewAssociateRequest;
import io.metersphere.agent.dto.AgentCaseReviewCreateRequest;
import io.metersphere.agent.dto.AgentCaseSearchRequest;
import io.metersphere.agent.dto.AgentCaseSubmitRequest;
import io.metersphere.agent.dto.AgentExecutionCreateRequest;
import io.metersphere.agent.dto.AgentExecutionPreflightRequest;
import io.metersphere.agent.constants.AgentTaskOrigin;
import io.metersphere.agent.dto.AgentExecutionEventsRequest;
import io.metersphere.agent.dto.AgentExecutionResolveRequest;
import io.metersphere.agent.dto.AgentModuleCreateRequest;
import io.metersphere.agent.dto.AgentProjectAddMembersRequest;
import io.metersphere.agent.dto.AgentProjectCreateRequest;
import io.metersphere.agent.dto.AgentProjectSearchRequest;
import io.metersphere.agent.dto.AgentTestPlanAssociateRequest;
import io.metersphere.agent.dto.AgentTestPlanCreateRequest;
import io.metersphere.agent.dto.AgentTestPlanSearchRequest;
import io.metersphere.agent.dto.AgentTaskTriggerRequest;
import io.metersphere.agent.dto.AgentTaskClaimRequest;
import io.metersphere.agent.dto.AgentRunnerEventsRequest;
import io.metersphere.agent.dto.AgentRunnerLeaseCompleteRequest;
import io.metersphere.agent.dto.AgentHumanCreateRequest;
import io.metersphere.agent.dto.AgentArtifactPrepareRequest;
import io.metersphere.agent.dto.AgentArtifactCommitRequest;
import io.metersphere.agent.dto.AgentExecutionStepSubmitRequest;
import io.metersphere.agent.dto.AgentCheckpointCreateRequest;
import io.metersphere.agent.dto.AgentHumanResponseRequest;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.agent.service.AgentExecutionArtifactService;
import io.metersphere.agent.service.AgentBugWriteService;
import io.metersphere.agent.service.AgentCaseReviewWriteService;
import io.metersphere.agent.service.AgentCaseWriteService;
import io.metersphere.agent.service.AgentExecutionService;
import io.metersphere.agent.service.AgentExecutionPreflightService;
import io.metersphere.agent.service.TestAssetCatalogService;
import io.metersphere.agent.service.AgentEnvironmentProfileService;
import io.metersphere.agent.service.AgentCredentialReferenceService;
import io.metersphere.agent.service.AgentPageObjectService;
import io.metersphere.agent.service.AgentBusinessFlowService;
import io.metersphere.agent.service.AgentFunctionalCaseSearchService;
import io.metersphere.agent.service.AgentFunctionalCaseSubmitService;
import io.metersphere.agent.service.AgentProjectService;
import io.metersphere.agent.service.AgentTestPlanQueryService;
import io.metersphere.agent.service.AgentTestPlanWriteService;
import io.metersphere.agent.service.AgentTaskTriggerService;
import io.metersphere.agent.service.AgentTaskClaimService;
import io.metersphere.agent.service.AgentTaskExecutionApplicationService;
import io.metersphere.agent.service.AgentHumanRequestService;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Collection;
import java.util.function.Function;
import io.metersphere.system.utils.Pager;
import java.util.UUID;

/**
 * 将原 switch 内置 Tool 注册为统一 Handler Bean。
 */
@Configuration
public class BuiltinAgentMcpToolConfig {

    @Bean
    public AgentMcpToolHandler functionalBatchSubmitTool(io.metersphere.agent.service.AgentMcpMaintenanceService service) {
        Map<String,Object> item = new LinkedHashMap<>(dtoSchema(AgentCaseSubmitRequest.class));
        item.put("required", List.of("caseId", "lastExecResult"));
        return tool("metersphere.functional.submit.batch", "Batch writeback, at most 100 results. Authorization is checked before writing; business failures are per-item. Reuse requestId only for the identical batch.",
                AgentTokenScope.FUNCTIONAL_SUBMIT, false,
                objectSchema(Map.of("projectId", stringSchema(), "testPlanId", stringSchema(), "executedBy", stringSchema(),
                        "executionTaskId", stringSchema(), "failFast", Map.of("type", "boolean"), "requestId", stringSchema(),
                        "results", Map.of("type", "array", "minItems", 1, "maxItems", 100, "items", item)), List.of("projectId", "results", "requestId")),
                args -> service.batch(convert(args, io.metersphere.agent.dto.AgentBatchSubmitRequest.class), requiredString(args,"requestId")));
    }

    @Bean
    public AgentMcpToolHandler executionHistoryTool(io.metersphere.agent.service.AgentMcpMaintenanceService service) {
        return tool("metersphere.execution.search", "Search personal MCP execution history, including terminal tasks. createdAfter/createdBefore are inclusive epoch milliseconds; current/pageSize provide stable newest-first pagination.",
                AgentTokenScope.AI_EXECUTION_READ, true, dtoSchema(io.metersphere.agent.dto.AgentExecutionHistoryRequest.class),
                args -> service.history(convert(args, io.metersphere.agent.dto.AgentExecutionHistoryRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler executionCheckpointResumeTool(io.metersphere.agent.service.AgentMcpMaintenanceService service) {
        return tool("metersphere.execution.checkpoint.resume", "Resume a personal task checkpoint with its one-time resumeToken and a fresh passed preflightId.",
                AgentTokenScope.AI_EXECUTION_RUN, false,
                objectSchema(Map.of("taskId", stringSchema(), "checkpointId", stringSchema(), "resumeToken", Map.of("type", "string", "minLength", 40, "maxLength", 128),
                        "preflightId", stringSchema(), "requestId", stringSchema()), List.of("taskId", "checkpointId", "resumeToken", "preflightId", "requestId")),
                args -> service.resume(requiredString(args,"taskId"), requiredString(args,"checkpointId"), convert(args,io.metersphere.agent.dto.AgentCheckpointResumeRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler bugTransitionsTool(io.metersphere.agent.service.AgentMcpMaintenanceService service) {
        return tool("metersphere.bug.transitions", "Get the bug's allowed workflow transitions and current concurrency version.", AgentTokenScope.BUG_READ, true,
                objectSchema(Map.of("projectId", stringSchema(), "bugId", stringSchema()), List.of("projectId", "bugId")),
                args -> service.transitions(requiredString(args,"projectId"), requiredString(args,"bugId")));
    }

    @Bean
    public AgentMcpToolHandler bugTransitionTool(io.metersphere.agent.service.AgentMcpMaintenanceService service) {
        return tool("metersphere.bug.transition", "Execute an allowed workflow transition using transitionId, targetStatusId and expectedUpdateTime.", AgentTokenScope.BUG_WRITE, false,
                objectSchema(Map.of("projectId", stringSchema(), "bugId", stringSchema(), "requestId", stringSchema(),
                        "transition", dtoSchema(io.metersphere.bug.dto.request.BugTransitionRequest.class)), List.of("projectId", "bugId", "transition", "requestId")),
                args -> service.transition(requiredString(args,"projectId"), requiredString(args,"bugId"),
                        convert(asObject(args,"transition"), io.metersphere.bug.dto.request.BugTransitionRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler testPlanUpdateTool(io.metersphere.agent.service.AgentMcpMaintenanceService service) {
        var patch = objectSchema(Map.of("name", Map.of("type","string","minLength",1,"maxLength",255), "description", stringSchema(),
                "tags", Map.of("type","array","items",stringSchema()), "plannedStartTime", Map.of("type","integer","minimum",0),
                "plannedEndTime", Map.of("type","integer","minimum",0), "automaticStatusUpdate",Map.of("type","boolean"),
                "repeatCase",Map.of("type","boolean"), "passThreshold",Map.of("type","number","minimum",0,"maximum",100)), List.of());
        return tool("metersphere.test_plan.update", "Patch plan name, description, tags, schedule or execution configuration. Omitted fields are preserved. Requires updateTime from test_plan.get; archived or executing plans are rejected.", AgentTokenScope.PLAN_WRITE, false,
                objectSchema(Map.of("projectId",stringSchema(),"testPlanId",stringSchema(),"expectedUpdateTime",Map.of("type","integer"),"patch",patch,"requestId",stringSchema()),List.of("projectId","testPlanId","expectedUpdateTime","patch","requestId")),
                args -> service.updatePlan(requiredString(args,"projectId"),requiredString(args,"testPlanId"),optionalLong(args,"expectedUpdateTime"),asObject(args,"patch")));
    }

    @Bean
    public AgentMcpToolHandler testPlanDisassociateTool(io.metersphere.agent.service.AgentMcpMaintenanceService service) {
        return tool("metersphere.test_plan.disassociate_cases", "Remove functional-case associations using testPlanCaseId values, not repository caseIds. At most 100; executing or archived plans are rejected.", AgentTokenScope.PLAN_WRITE, false,
                objectSchema(Map.of("projectId",stringSchema(),"testPlanId",stringSchema(),"associationIds",Map.of("type","array","minItems",1,"maxItems",100,"uniqueItems",true,"items",stringSchema()),"requestId",stringSchema()),List.of("projectId","testPlanId","associationIds","requestId")),
                args -> service.disassociate(requiredString(args,"projectId"),requiredString(args,"testPlanId"),stringList(args,"associationIds")));
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> asObject(Map<String,Object> args, String key) {
        if (!(args.get(key) instanceof Map<?,?>)) throw new MSException("VALIDATION_ERROR");
        return (Map<String,Object>)args.get(key);
    }

    @Bean
    public AgentMcpToolHandler assetCatalogSearchTool(io.metersphere.agent.service.GlobalAssetCatalogService service) {
        return tool("metersphere.asset.catalog.search","Search published assets. Required assetTypes (e.g. [\"CASE\"]); use limit (1-100), not pageSize. sourceProjectId (legacy projectId) selects organization context and Token whitelist only.",AgentTokenScope.AI_ASSET_READ,true,
                globalAssetSchema(objectSchema(Map.of("projectId",stringSchema(),"assetTypes",Map.of("type","array","minItems",1,"maxItems",11,"uniqueItems",true,"items",Map.of("type","string","enum",List.of("CASE","DOCUMENT","PLAN","DATASET","ENVIRONMENT","PAGE_OBJECT","BUSINESS_FLOW","COMMON_STEP","API_DEFINITION","EVIDENCE","BUG"))),"keyword",stringSchema(),"status",Map.of("type","string","enum",List.of("PUBLISHED")),"updatedAfter",Map.of("type","integer","minimum",0),"cursor",stringSchema(),"limit",Map.of("type","integer","minimum",1,"maximum",100)),List.of("projectId","assetTypes"))),
                args->pageResponse(service.searchByTypes(catalogProject(args),stringList(args,"assetTypes"),(String)args.get("keyword"),(String)args.get("status"),optionalLong(args,"updatedAfter"),cursorPage(args),optionalInt(args,"limit",20))));
    }
    @Bean public AgentMcpToolHandler assetGetTool(io.metersphere.agent.service.GlobalAssetCatalogService service){return tool("metersphere.asset.get","Get test-asset metadata or one immutable version.",AgentTokenScope.AI_ASSET_READ,true,globalAssetSchema(objectSchema(Map.of("projectId",stringSchema(),"assetType",stringSchema(),"assetId",stringSchema(),"versionId",stringSchema()),List.of("projectId","assetType","assetId"))),args->{String projectId=requiredString(globalAssetContext(args),"projectId"),assetType=requiredString(args,"assetType"),assetId=requiredString(args,"assetId"),versionId=(String)args.get("versionId");if(StringUtils.isBlank(versionId))return service.detail(projectId,assetType,assetId);var version=service.version(projectId,versionId);if(!assetType.equalsIgnoreCase(version.getAssetType())||!assetId.equals(version.getAssetId()))throw new MSException("ASSET_VERSION_MISMATCH");return version;});}
    @Bean public AgentMcpToolHandler assetVersionGetTool(io.metersphere.agent.service.GlobalAssetCatalogService service){return tool("metersphere.asset.version.get","Get one immutable asset version.",AgentTokenScope.AI_ASSET_READ,true,globalAssetSchema(objectSchema(Map.of("projectId",stringSchema(),"versionId",stringSchema()),List.of("projectId","versionId"))),args->service.version(requiredString(globalAssetContext(args),"projectId"),requiredString(args,"versionId")));}
    @Bean public AgentMcpToolHandler assetRelationListTool(TestAssetCatalogService service){return tool("metersphere.asset.relation.list","List asset relations.",AgentTokenScope.AI_ASSET_READ,true,objectSchema(Map.of("projectId",stringSchema(),"assetType",stringSchema(),"assetId",stringSchema(),"relationType",stringSchema(),"keyword",stringSchema(),"cursor",stringSchema(),"limit",Map.of("type","integer","minimum",1,"maximum",100)),List.of("projectId")),args->pageResponse(service.relations(requiredString(args,"projectId"),(String)args.get("assetType"),(String)args.get("assetId"),(String)args.get("relationType"),(String)args.get("keyword"),cursorPage(args),optionalInt(args,"limit",20))));}
    @Bean public AgentMcpToolHandler environmentProfileListTool(AgentEnvironmentProfileService service){return tool("metersphere.environment.profile.list","List executable environment profiles.",AgentTokenScope.AI_ASSET_READ,true,objectSchema(Map.of("projectId",stringSchema()),List.of("projectId")),args->service.list(requiredString(args,"projectId")));}
    @Bean public AgentMcpToolHandler environmentProfileGetTool(AgentEnvironmentProfileService service){return tool("metersphere.environment.profile.get","Get an executable environment profile in the authorized project.",AgentTokenScope.AI_ASSET_READ,true,objectSchema(Map.of("projectId",stringSchema(),"environmentProfileId",stringSchema()),List.of("projectId","environmentProfileId")),args->service.get(requiredString(args,"projectId"),requiredString(args,"environmentProfileId")));}
    @Bean public AgentMcpToolHandler credentialMetadataListTool(AgentCredentialReferenceService service){return tool("metersphere.credential.metadata.list","List credential metadata for an environment profile without secretRef or secret value.",AgentTokenScope.AI_CREDENTIAL_READ_METADATA,true,objectSchema(Map.of("projectId",stringSchema(),"environmentProfileId",stringSchema(),"businessRole",stringSchema()),List.of("projectId","environmentProfileId")),args->service.listByEnvironmentProfile(requiredString(args,"projectId"),requiredString(args,"environmentProfileId"),(String)args.get("businessRole")));}
    @Bean public AgentMcpToolHandler pageObjectGetTool(AgentPageObjectService service){return tool("metersphere.page_object.get","Get a published governed page object and its semantic locators in the authorized project.",AgentTokenScope.AI_ASSET_READ,true,objectSchema(Map.of("projectId",stringSchema(),"pageObjectId",stringSchema()),List.of("projectId","pageObjectId")),args->{var page=service.get(requiredString(args,"projectId"),requiredString(args,"pageObjectId"));if(!"PUBLISHED".equals(page.getStatus()))throw new MSException("PUBLISHED_PAGE_OBJECT_REQUIRED");return page;});}
    @Bean public AgentMcpToolHandler businessFlowGetTool(AgentBusinessFlowService service){return tool("metersphere.business_flow.get","Get a published governed business flow in the authorized project.",AgentTokenScope.AI_ASSET_READ,true,objectSchema(Map.of("projectId",stringSchema(),"businessFlowId",stringSchema()),List.of("projectId","businessFlowId")),args->{var flow=service.get(requiredString(args,"projectId"),requiredString(args,"businessFlowId"));if(!"PUBLISHED".equals(flow.getStatus()))throw new MSException("PUBLISHED_BUSINESS_FLOW_REQUIRED");return flow;});}
    @Bean public AgentMcpToolHandler datasetMetadataGetTool(io.metersphere.agent.service.GlobalAssetCatalogService service){return tool("metersphere.dataset.metadata.get","Get published dataset metadata without secret data values.",AgentTokenScope.AI_ASSET_READ,true,globalAssetSchema(objectSchema(Map.of("projectId",stringSchema(),"datasetId",stringSchema()),List.of("projectId","datasetId"))),args->service.detail(requiredString(globalAssetContext(args),"projectId"),"DATASET",requiredString(args,"datasetId")));}

    @Bean
    public AgentMcpToolHandler functionalSearchTool(AgentFunctionalCaseSearchService service) {
        return tool("metersphere.functional.search",
                "Search functional test cases. Optional projectId accepts internal project id, UI project number, or exact project name; when omitted it uses Agent Token current/default project.",
                AgentTokenScope.FUNCTIONAL_READ, true,
                dtoSchema(AgentCaseSearchRequest.class),
                args -> service.search(convert(args, AgentCaseSearchRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler functionalGetTool(AgentFunctionalCaseSearchService service) {
        return tool("metersphere.functional.get", "Get functional test case detail", AgentTokenScope.FUNCTIONAL_READ, true,
                objectSchema(Map.of("caseId", stringSchema(), "includeSteps", Map.of("type", "boolean"), "testPlanId", stringSchema()), List.of("caseId")),
                args -> {
                    boolean includeSteps = !args.containsKey("includeSteps")
                            || BooleanUtils.toBoolean(String.valueOf(args.get("includeSteps")));
                    return service.getReadableById(requiredString(args, "caseId"), includeSteps, (String) args.get("testPlanId"));
                });
    }

    @Bean
    public AgentMcpToolHandler functionalModulesTool(AgentFunctionalCaseSearchService service) {
        return tool("metersphere.functional.modules",
                "List functional case modules by project. projectId accepts internal project id, UI project number, or exact project name.",
                AgentTokenScope.FUNCTIONAL_READ, true,
                objectSchema(Map.of("projectId", stringSchema()), List.of("projectId")),
                args -> service.listModules(requiredString(args, "projectId")));
    }

    @Bean
    public AgentMcpToolHandler functionalSubmitTool(AgentFunctionalCaseSubmitService service) {
        return tool("metersphere.functional.submit",
                "Submit functional case execution result. projectId accepts internal project id, UI project number, or exact project name.",
                AgentTokenScope.FUNCTIONAL_SUBMIT, false,
                dtoSchema(AgentCaseSubmitRequest.class),
                args -> {
                    service.submit(convert(args, AgentCaseSubmitRequest.class));
                    return Map.of("ok", true);
                });
    }

    @Bean
    public AgentMcpToolHandler functionalModuleCreateTool(AgentCaseWriteService service) {
        return tool("metersphere.functional.module.create",
                "Create functional case module. projectId accepts internal project id, UI project number, or exact project name.",
                AgentTokenScope.CASE_WRITE, false,
                dtoSchema(AgentModuleCreateRequest.class),
                args -> service.createModule(convert(args, AgentModuleCreateRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler functionalCaseCreateTool(AgentCaseWriteService service) {
        return tool("metersphere.functional.case.create",
                "Create functional case. projectId accepts internal project id, UI project number, or exact project name.",
                AgentTokenScope.CASE_WRITE, false,
                dtoSchema(AgentCaseCreateRequest.class),
                args -> service.createCase(convert(args, AgentCaseCreateRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler functionalCaseBatchCreateTool(AgentCaseWriteService service) {
        return tool("metersphere.functional.case.batch_create",
                "Batch create functional cases. projectId accepts internal project id, UI project number, or exact project name.",
                AgentTokenScope.CASE_WRITE, false,
                dtoSchema(AgentCaseBatchCreateRequest.class),
                args -> service.batchCreate(convert(args, AgentCaseBatchCreateRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler bugSearchTool(AgentBugWriteService service) {
        return tool("metersphere.bug.search", "Search bugs", AgentTokenScope.BUG_READ, true,
                dtoSchema(AgentBugSearchRequest.class),
                args -> service.search(convert(args, AgentBugSearchRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler bugGetTool(AgentBugWriteService service) {
        return tool("metersphere.bug.get", "Get bug detail", AgentTokenScope.BUG_READ, true,
                objectSchema(Map.of("bugId", stringSchema()), List.of("bugId")),
                args -> service.get(requiredString(args, "bugId")));
    }

    @Bean
    public AgentMcpToolHandler bugCreateTool(AgentBugWriteService service) {
        return tool("metersphere.bug.create", "Create bug", AgentTokenScope.BUG_WRITE, false,
                dtoSchema(AgentBugCreateRequest.class),
                args -> service.create(convert(args, AgentBugCreateRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler bugUpdateTool(AgentBugWriteService service) {
        return tool("metersphere.bug.update", "Update bug", AgentTokenScope.BUG_WRITE, false,
                dtoSchema(AgentBugUpdateRequest.class),
                args -> service.update(convert(args, AgentBugUpdateRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler bugBatchUpdateTool(AgentBugWriteService service) {
        return tool("metersphere.bug.batch_update", "Update 1-100 bugs sequentially; earlier successes persist on failure.", AgentTokenScope.BUG_WRITE, false,
                objectSchema(Map.of("updates", Map.of("type", "array", "minItems", 1, "maxItems", 100,
                        "items", dtoSchema(AgentBugUpdateRequest.class))), List.of("updates")),
                args -> {
                    if (!(args.get("updates") instanceof List<?> updates) || updates.isEmpty() || updates.size() > 100
                            || updates.stream().anyMatch(item -> !(item instanceof Map))) {
                        throw new MSException("AGENT_VALIDATION_ERROR");
                    }
                    return updates.stream().map(item -> service.update(convert((Map<String, Object>) item, AgentBugUpdateRequest.class))).toList();
                });
    }

    @Bean
    public AgentMcpToolHandler projectCreateTool(AgentProjectService service) {
        return tool("metersphere.project.create", "Create project", AgentTokenScope.PROJECT_WRITE, false,
                dtoSchema(AgentProjectCreateRequest.class),
                args -> service.create(convert(args, AgentProjectCreateRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler projectMembersAddTool(AgentProjectService service) {
        return tool("metersphere.project.members.add", "Add project members", AgentTokenScope.PROJECT_WRITE, false,
                dtoSchema(AgentProjectAddMembersRequest.class),
                args -> {
                    service.addMembers(convert(args, AgentProjectAddMembersRequest.class));
                    return Map.of("ok", true);
                });
    }

    @Bean
    public AgentMcpToolHandler projectSearchTool(AgentProjectService service) {
        return tool("metersphere.project.search",
                "Search projects by internal project id, project name, or project number. Supports page/pageSize/includeArchived; returns items/total/hasMore.",
                AgentTokenScope.PROJECT_READ, true,
                objectSchema(Map.of(
                        "keyword", stringSchema(),
                        "page", Map.of("type", "integer", "minimum", 1),
                        "pageSize", Map.of("type", "integer", "minimum", 1, "maximum", 100),
                        "limit", Map.of("type", "integer", "minimum", 1, "maximum", 200),
                        "includeArchived", Map.of("type", "boolean")
                ), List.of()),
                args -> service.search(convert(args, AgentProjectSearchRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler projectListTool(AgentProjectService service) {
        return tool("metersphere.project.list",
                "List projects accessible to the current Agent Token user. Same contract as metersphere.project.search.",
                AgentTokenScope.PROJECT_READ, true,
                objectSchema(Map.of(
                        "keyword", stringSchema(),
                        "page", Map.of("type", "integer", "minimum", 1),
                        "pageSize", Map.of("type", "integer", "minimum", 1, "maximum", 100),
                        "limit", Map.of("type", "integer", "minimum", 1, "maximum", 200),
                        "includeArchived", Map.of("type", "boolean")
                ), List.of()),
                args -> service.search(convert(args, AgentProjectSearchRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler projectGetTool(AgentProjectService service) {
        return tool("metersphere.project.get", "Get project detail", AgentTokenScope.PROJECT_READ, true,
                objectSchema(Map.of("projectId", stringSchema()), List.of("projectId")),
                args -> service.get(requiredString(args, "projectId")));
    }

    @Bean
    public AgentMcpToolHandler testPlanCreateTool(AgentTestPlanWriteService service) {
        return tool("metersphere.test_plan.create", "Create test plan", AgentTokenScope.PLAN_WRITE, false,
                dtoSchema(AgentTestPlanCreateRequest.class),
                args -> service.create(convert(args, AgentTestPlanCreateRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler testPlanAssociateTool(AgentTestPlanWriteService service) {
        return tool("metersphere.test_plan.associate_cases", "Associate cases to test plan", AgentTokenScope.PLAN_WRITE, false,
                dtoSchema(AgentTestPlanAssociateRequest.class),
                args -> {
                    service.associate(convert(args, AgentTestPlanAssociateRequest.class));
                    return Map.of("ok", true);
                });
    }

    @Bean
    public AgentMcpToolHandler testPlanGetTool(io.metersphere.agent.service.AgentMcpMaintenanceService service) {
        return tool("metersphere.test_plan.get", "Get test plan detail", AgentTokenScope.PLAN_READ, true,
                objectSchema(Map.of("testPlanId", stringSchema()), List.of("testPlanId")),
                args -> service.getPlan(requiredString(args, "testPlanId")));
    }

    @Bean
    public AgentMcpToolHandler testPlanSearchTool(AgentTestPlanQueryService service) {
        return tool("metersphere.test_plan.search",
                "Search test plans by projectId, keyword, status, includeArchived, page, and pageSize.",
                AgentTokenScope.PLAN_READ, true,
                objectSchema(Map.of(
                        "projectId", stringSchema(),
                        "keyword", stringSchema(),
                        "status", stringSchema(),
                        "includeArchived", Map.of("type", "boolean"),
                        "page", Map.of("type", "integer", "minimum", 1),
                        "pageSize", Map.of("type", "integer", "minimum", 1, "maximum", 100)
                ), List.of("projectId")),
                args -> service.search(convert(args, AgentTestPlanSearchRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler testPlanCasesTool(AgentTestPlanQueryService service) {
        return tool("metersphere.test_plan.cases",
                "List functional cases in a test plan. Requires projectId and testPlanId.",
                AgentTokenScope.FUNCTIONAL_READ, true,
                objectSchema(Map.of(
                        "projectId", stringSchema(),
                        "testPlanId", stringSchema(),
                        "current", Map.of("type", "integer", "minimum", 1),
                        "pageSize", Map.of("type", "integer", "minimum", 1, "maximum", 100),
                        "includeSteps", Map.of("type", "boolean")
                ), List.of("projectId", "testPlanId")),
                args -> service.cases(requiredString(args, "projectId"), requiredString(args, "testPlanId"),
                        optionalInt(args, "current", 1), optionalInt(args, "pageSize", 50),
                        optionalBool(args, "includeSteps", true)));
    }

    @Bean
    public AgentMcpToolHandler executionResolveTool(AgentExecutionService service) {
        return tool("metersphere.execution.resolve",
                "Resolve project, test plan, and functional case execution scope before creating an AI execution task.",
                AgentTokenScope.AI_EXECUTION_READ, true,
                dtoSchema(AgentExecutionResolveRequest.class),
                args -> service.resolve(convert(args, AgentExecutionResolveRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler executionPreflightTool(AgentExecutionPreflightService service) {
        return tool("metersphere.execution.preflight", "Validate and freeze scope, environment, credential and policy before creating a PERSONAL_MCP execution.",
                AgentTokenScope.TASK_CLAIM, false,
                objectSchema(Map.of("projectId", stringSchema(), "caseIds", Map.of("type","array","maxItems",100,"items",stringSchema()),
                        "testPlanId", stringSchema(), "environmentProfileId", stringSchema(), "credentialReferenceId", stringSchema(),
                        "runnerType", stringSchema(), "requiredCapabilities", Map.of("type","array","maxItems",32,"items",stringSchema()),
                        "requestId", stringSchema()), List.of("projectId","environmentProfileId","runnerType","requestId")),
                args -> {AgentExecutionPreflightRequest request=convert(args,AgentExecutionPreflightRequest.class);request.setTaskOrigin(AgentTaskOrigin.PERSONAL_MCP);return service.preflight(request);});
    }

    @Bean
    public AgentMcpToolHandler executionCreateTool(AgentExecutionService service) {
        return tool("metersphere.execution.create",
                "Create an AI execution task. Backend revalidates project, plan, cases, and confirmation constraints.",
                AgentTokenScope.TASK_CLAIM, false,
                dtoSchema(AgentExecutionCreateRequest.class),
                args -> service.createPersonalMcp(convert(args, AgentExecutionCreateRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler taskSearchTool(AgentTaskClaimService service) {
        return tool("metersphere.task.search", "Search PERSONAL_MCP tasks visible to the current token.",
                AgentTokenScope.TASK_READ, true,
                dtoSchema(AgentTaskClaimRequest.class),
                args -> service.search(convert(args, AgentTaskClaimRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler taskGetTool(AgentTaskClaimService service) {
        return tool("metersphere.task.get", "Get a PERSONAL_MCP task and its frozen execution context.",
                AgentTokenScope.TASK_READ, true,
                objectSchema(Map.of("taskId", stringSchema()), List.of("taskId")),
                args -> service.getPersonalTask(requiredString(args, "taskId")));
    }

    @Bean
    public AgentMcpToolHandler handoffClaimTool(io.metersphere.agent.service.PersonalHandoffService service) {
        return tool("metersphere.handoff.claim", "Redeem your short-lived handoff once and claim its frozen personal task.",
                AgentTokenScope.TASK_CLAIM, false,
                objectSchema(Map.of("reference", stringSchema(), "capabilities", Map.of("type", "array", "items", stringSchema(), "maxItems", 100)), List.of("reference")),
                args -> service.claim(requiredString(args, "reference"), convert(Map.of("capabilities", args.getOrDefault("capabilities", List.of())), AgentTaskClaimRequest.class).getCapabilities()));
    }

    @Bean
    public AgentMcpToolHandler taskClaimTool(AgentTaskExecutionApplicationService service) {
        return tool("metersphere.task.claim", "Atomically claim a PERSONAL_MCP task and receive an execution lease.",
                AgentTokenScope.TASK_CLAIM, false,
                dtoSchema(AgentTaskClaimRequest.class),
                args -> service.claim(convert(args, AgentTaskClaimRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler taskLeaseHeartbeatTool(AgentTaskExecutionApplicationService service) {
        return tool("metersphere.task.lease.heartbeat", "Renew the current execution lease.",
                AgentTokenScope.TASK_CLAIM, false,
                objectSchema(Map.of("leaseId", stringSchema(), "leaseToken", stringSchema()),
                        List.of("leaseId", "leaseToken")),
                args -> {
                    service.heartbeatLease(requiredString(args, "leaseId"), requiredString(args, "leaseToken"));
                    return Map.of("ok", true);
                });
    }

    @Bean
    public AgentMcpToolHandler taskReleaseTool(AgentTaskExecutionApplicationService service) {
        return tool("metersphere.task.release", "Release a claimed task and record a safe reason.",
                AgentTokenScope.TASK_RESULT_WRITE, false,
                objectSchema(Map.of("taskId", stringSchema(), "leaseId", stringSchema(),
                                "leaseToken", stringSchema(), "reason", stringSchema()),
                        List.of("taskId", "leaseId", "leaseToken")),
                args -> {
                    service.release(requiredString(args, "taskId"), requiredString(args, "leaseId"),
                            requiredString(args, "leaseToken"), (String) args.get("reason"));
                    return Map.of("ok", true);
                });
    }

    @Bean
    public AgentMcpToolHandler executionEventsBatchTool(AgentTaskExecutionApplicationService service) {
        return tool("metersphere.execution.events.batch", "Append an ordered, idempotent batch of execution events.",
                AgentTokenScope.TASK_EVENT_WRITE, false,
                leasedSchema(AgentRunnerEventsRequest.class, List.of("leaseToken")),
                args -> {
                    String leaseId = requiredString(args, "leaseId");
                    AgentRunnerEventsRequest request = convert(args, AgentRunnerEventsRequest.class);
                    request.setLeaseId(leaseId);
                    service.appendEvents(leaseId, requiredString(args, "leaseToken"), request);
                    return Map.of("ok", true);
                });
    }

    @Bean
    public AgentMcpToolHandler executionStepResultReadTool(AgentTaskExecutionApplicationService service){
        return tool("metersphere.execution.step.result.get","Read a persisted step result by requestId after a lost response or expired lease. Requires authorized access to the personal task; never replays a mutation.",
                AgentTokenScope.TASK_READ,true,objectSchema(Map.of("taskId",stringSchema(),"executionId",stringSchema(),"stepId",stringSchema(),"requestId",stringSchema()),List.of("taskId","executionId","stepId","requestId")),
                args->service.readStepResult(requiredString(args,"taskId"),requiredString(args,"executionId"),requiredString(args,"stepId"),requiredString(args,"requestId")));
    }

    @Bean
    public AgentMcpToolHandler executionStepSubmitTool(AgentTaskExecutionApplicationService service) {
        return tool("metersphere.execution.step.submit", "Submit immutable step facts using the frozen contract: v1 uses ordered actual values; v2 requires unique assertionId and typed actual values (DECIMAL/INTEGER as strings). Never submit expected/operator overrides. Reuse requestId and payload for retries; changed payloads conflict.",
                AgentTokenScope.TASK_RESULT_WRITE, false,
                dtoSchema(AgentExecutionStepSubmitRequest.class),
                args -> service.submitStepResult(convert(args, AgentExecutionStepSubmitRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler executionCompleteTool(AgentTaskExecutionApplicationService service) {
        return terminalExecutionTool("metersphere.execution.complete", "COMPLETED", service);
    }

    @Bean
    public AgentMcpToolHandler executionFailTool(AgentTaskExecutionApplicationService service) {
        return terminalExecutionTool("metersphere.execution.fail", "FAILED", service);
    }

    @Bean
    public AgentMcpToolHandler artifactPrepareTool(AgentTaskExecutionApplicationService service) {
        return tool("metersphere.artifact.prepare", "Prepare a bounded evidence upload.",
                AgentTokenScope.ARTIFACT_WRITE, false,
                dtoSchema(AgentArtifactPrepareRequest.class),
                args -> service.prepareArtifact(convert(args, AgentArtifactPrepareRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler artifactCommitTool(AgentTaskExecutionApplicationService service) {
        return tool("metersphere.artifact.commit", "Verify and commit a previously uploaded evidence artifact.",
                AgentTokenScope.ARTIFACT_WRITE, false,
                dtoSchema(AgentArtifactCommitRequest.class),
                args -> service.commitArtifact(convert(args, AgentArtifactCommitRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler humanRequestCreateTool(AgentTaskExecutionApplicationService service) {
        return tool("metersphere.human_request.create", "Request human approval, input, login or review.",
                AgentTokenScope.TASK_RESULT_WRITE, false,
                leasedSchema(AgentHumanCreateRequest.class, List.of("taskId", "leaseId", "leaseToken")),
                args -> service.createHumanRequest(requiredString(args, "taskId"), requiredString(args, "leaseId"),
                        requiredString(args, "leaseToken"), convert(args, AgentHumanCreateRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler humanRequestGetTool(AgentHumanRequestService service,
                                                    AgentTaskClaimService taskClaimService) {
        return tool("metersphere.human_request.get", "Read a human intervention request for a task.",
                AgentTokenScope.TASK_READ, true,
                objectSchema(Map.of("taskId", stringSchema(), "requestId", stringSchema()),
                        List.of("taskId", "requestId")),
                args -> {
                    String taskId = requiredString(args, "taskId");
                    String requestId = requiredString(args, "requestId");
                    taskClaimService.getPersonalTask(taskId);
                    return service.list(taskId).stream()
                            .filter(item -> requestId.equals(item.getId()))
                            .findFirst().orElseThrow(() -> new MSException("HUMAN_REQUEST_NOT_FOUND"));
                });
    }

    public AgentMcpToolHandler executionTriggerCreateTool(AgentTaskTriggerService service) {
        return tool("metersphere.execution.trigger.create",
                "Create a CRON, EVENT, or MANUAL execution trigger. The backend validates project access and the frozen task template.",
                AgentTokenScope.PLATFORM_AUTOMATION_MANAGE, false,
                dtoSchema(AgentTaskTriggerRequest.class),
                args -> service.create(convert(args, AgentTaskTriggerRequest.class)));
    }

    public AgentMcpToolHandler executionTriggerUpdateTool(AgentTaskTriggerService service) {
        return tool("metersphere.execution.trigger.update", "Update an existing execution trigger.",
                AgentTokenScope.PLATFORM_AUTOMATION_MANAGE, false,
                Map.of("type", "object", "properties", Map.of(
                        "triggerId", stringSchema(), "request", dtoSchema(AgentTaskTriggerRequest.class)),
                        "required", List.of("triggerId", "request")),
                args -> service.update(requiredString(args, "triggerId"),
                        convert((Map<String, Object>) args.get("request"), AgentTaskTriggerRequest.class)));
    }

    public AgentMcpToolHandler executionTriggerListTool(AgentTaskTriggerService service) {
        return tool("metersphere.execution.trigger.list", "List execution triggers for a project.",
                AgentTokenScope.PLATFORM_AUTOMATION_MANAGE, true,
                objectSchema(Map.of("projectId", stringSchema()), List.of("projectId")),
                args -> service.list(requiredString(args, "projectId")));
    }

    public AgentMcpToolHandler executionTriggerFireTool(AgentTaskTriggerService service) {
        return tool("metersphere.execution.trigger.fire", "Immediately fire an existing execution trigger.",
                AgentTokenScope.PLATFORM_AUTOMATION_MANAGE, false,
                objectSchema(Map.of("triggerId", stringSchema()), List.of("triggerId")),
                args -> service.manualFire(requiredString(args, "triggerId")));
    }

    @Bean
    public AgentMcpToolHandler executionGetTool(AgentExecutionService service,AgentTaskClaimService taskClaims) {
        return tool("metersphere.execution.get", "Get AI execution task detail.",
                AgentTokenScope.AI_EXECUTION_READ, true,
                objectSchema(Map.of("executionTaskId", stringSchema()), List.of("executionTaskId")),
                args -> {String id=requiredString(args,"executionTaskId");taskClaims.getPersonalTask(id);return service.get(id);});
    }

    @Bean
    public AgentMcpToolHandler executionEventsTool(AgentExecutionService service,AgentTaskClaimService taskClaims) {
        return tool("metersphere.execution.events", "Read append-only AI execution events.",
                AgentTokenScope.AI_EXECUTION_READ, true,
                objectSchema(Map.of(
                        "executionTaskId", stringSchema(),
                        "cursor", Map.of("type", "integer", "minimum", 0),
                        "limit", Map.of("type", "integer", "minimum", 1, "maximum", 500)
                ), List.of("executionTaskId")),
                args -> {String id=requiredString(args,"executionTaskId");taskClaims.getPersonalTask(id);return service.events(id, convert(args, AgentExecutionEventsRequest.class));});
    }

    @Bean
    public AgentMcpToolHandler executionCancelTool(AgentExecutionService service,AgentTaskClaimService taskClaims) {
        return tool("metersphere.execution.cancel", "Cancel an AI execution task.",
                AgentTokenScope.AI_EXECUTION_CANCEL, false,
                objectSchema(Map.of("executionTaskId", stringSchema(), "reason", stringSchema()), List.of("executionTaskId")),
                args -> {String id=requiredString(args,"executionTaskId");taskClaims.getPersonalTask(id);return service.cancel(id,(String)args.get("reason"));});
    }

    @Bean
    public AgentMcpToolHandler executionResumeTool(AgentExecutionService service,AgentTaskClaimService taskClaims) {
        return tool("metersphere.execution.resume", "Resume an AI execution task after manual login is ready.",
                AgentTokenScope.AI_EXECUTION_LOGIN, false,
                objectSchema(Map.of("executionTaskId", stringSchema(), "reason", stringSchema()), List.of("executionTaskId")),
                args -> {String id=requiredString(args,"executionTaskId");taskClaims.getPersonalTask(id);return service.loginReady(id,(String)args.get("reason"));});
    }

    @Bean public AgentMcpToolHandler executionPauseTool(AgentExecutionService service,AgentTaskClaimService taskClaims){return tool("metersphere.execution.pause","Pause a PERSONAL_MCP execution.",AgentTokenScope.AI_EXECUTION_RUN,false,objectSchema(Map.of("executionTaskId",stringSchema(),"reason",stringSchema(),"requestId",stringSchema()),List.of("executionTaskId","requestId")),args->{String id=requiredString(args,"executionTaskId");taskClaims.getPersonalTask(id);return service.pause(id,(String)args.get("reason"));});}
    @Bean public AgentMcpToolHandler executionRetryTool(AgentExecutionService service,AgentTaskClaimService taskClaims){return tool("metersphere.execution.retry","Retry a terminal PERSONAL_MCP execution using its frozen scope.",AgentTokenScope.AI_EXECUTION_RUN,false,objectSchema(Map.of("executionTaskId",stringSchema(),"reason",stringSchema(),"requestId",stringSchema()),List.of("executionTaskId","requestId")),args->{String id=requiredString(args,"executionTaskId");taskClaims.getPersonalTask(id);return service.retry(id,(String)args.get("reason"));});}
    @Bean public AgentMcpToolHandler executionCheckpointCreateTool(AgentTaskExecutionApplicationService service){return tool("metersphere.execution.checkpoint.create","Persist a hashed execution checkpoint and release the active lease.",AgentTokenScope.TASK_RESULT_WRITE,false,objectSchema(Map.of("taskId",stringSchema(),"leaseId",stringSchema(),"leaseToken",stringSchema(),"executionId",stringSchema(),"reason",stringSchema(),"stateSnapshot",stringSchema(),"requestId",stringSchema()),List.of("taskId","leaseId","leaseToken","executionId","reason","stateSnapshot","requestId")),args->service.createCheckpoint(requiredString(args,"taskId"),requiredString(args,"leaseId"),requiredString(args,"leaseToken"),convert(args,AgentCheckpointCreateRequest.class)));}
    @Bean public AgentMcpToolHandler humanRequestListTool(AgentHumanRequestService service,AgentTaskClaimService taskClaims){return tool("metersphere.human_request.list","List human requests for a PERSONAL_MCP task.",AgentTokenScope.TASK_READ,true,objectSchema(Map.of("taskId",stringSchema()),List.of("taskId")),args->{String id=requiredString(args,"taskId");taskClaims.getPersonalTask(id);return service.list(id);});}
    @Bean public AgentMcpToolHandler humanRequestRespondTool(AgentHumanRequestService service,AgentTaskClaimService taskClaims){return tool("metersphere.human_request.respond","Respond as the token owner; first valid recipient wins.",AgentTokenScope.AI_EXECUTION_LOGIN,false,objectSchema(Map.of("taskId",stringSchema(),"humanRequestId",stringSchema(),"requestId",stringSchema(),"action",stringSchema(),"response",stringSchema(),"expectedVersion",Map.of("type","integer","minimum",0)),List.of("taskId","humanRequestId","requestId","action","expectedVersion")),args->{String taskId=requiredString(args,"taskId");taskClaims.getPersonalTask(taskId);var token=AgentTokenContext.get();if(token==null)throw new MSException("AUTHENTICATION_REQUIRED");return service.respond(taskId,requiredString(args,"humanRequestId"),convert(args,AgentHumanResponseRequest.class),token.getUserId());});}
    @Bean public AgentMcpToolHandler artifactListTool(AgentExecutionArtifactService service,AgentTaskClaimService taskClaims){return tool("metersphere.artifact.list","List redacted evidence metadata for a PERSONAL_MCP task.",AgentTokenScope.TASK_READ,true,objectSchema(Map.of("taskId",stringSchema()),List.of("taskId")),args->{String id=requiredString(args,"taskId");taskClaims.getPersonalTask(id);return service.list(id);});}
    @Bean public AgentMcpToolHandler executionResultGetTool(AgentExecutionService service,AgentTaskClaimService taskClaims){return tool("metersphere.execution.result.get","Get the current result and verdict for a PERSONAL_MCP task.",AgentTokenScope.TASK_READ,true,objectSchema(Map.of("taskId",stringSchema()),List.of("taskId")),args->{var task=taskClaims.getPersonalTask(requiredString(args,"taskId"));return Map.of("taskId",task.getId(),"status",StringUtils.defaultString(task.getStatus()),"verdict",StringUtils.defaultString(task.getVerdict()),"verdictReason",StringUtils.defaultString(task.getVerdictReason()),"traceId",StringUtils.defaultString(task.getTraceId()));});}
    @Bean public AgentMcpToolHandler writebackStatusGetTool(AgentTaskClaimService taskClaims){return tool("metersphere.writeback.status.get","Get writeback and artifact reconciliation status.",AgentTokenScope.TASK_READ,true,objectSchema(Map.of("taskId",stringSchema()),List.of("taskId")),args->{var task=taskClaims.getPersonalTask(requiredString(args,"taskId"));return Map.of("taskId",task.getId(),"writebackStatus",StringUtils.defaultString(task.getWritebackStatus()),"artifactStatus",StringUtils.defaultString(task.getArtifactStatus()),"traceId",StringUtils.defaultString(task.getTraceId()));});}

    @Bean
    public AgentMcpToolHandler caseReviewCreateTool(AgentCaseReviewWriteService service) {
        return tool("metersphere.case_review.create", "Create case review", AgentTokenScope.REVIEW_WRITE, false,
                dtoSchema(AgentCaseReviewCreateRequest.class),
                args -> service.create(convert(args, AgentCaseReviewCreateRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler caseReviewLinkedPreviewTool(AgentCaseReviewWriteService service) {
        return tool("metersphere.case_review.linked.preview","Preview creation of a review for an existing unpaired plan. Creates no business objects. Keep requestId for confirmation.",AgentTokenScope.REVIEW_WRITE,false,
                dtoSchema(io.metersphere.agent.dto.AgentLinkedReviewPreviewRequest.class),args->service.previewLinked(convert(args,io.metersphere.agent.dto.AgentLinkedReviewPreviewRequest.class)));
    }
    @Bean
    public AgentMcpToolHandler caseReviewLinkedConfirmTool(AgentCaseReviewWriteService service) {
        return tool("metersphere.case_review.linked.confirm","Confirm the original preview and create the linked review idempotently. Requires current plan and review permissions and project service grant.",AgentTokenScope.REVIEW_WRITE,false,
                dtoSchema(io.metersphere.agent.dto.AgentLinkedReviewConfirmRequest.class),args->service.confirmLinked(convert(args,io.metersphere.agent.dto.AgentLinkedReviewConfirmRequest.class)));
    }

    @Bean
    public AgentMcpToolHandler caseReviewAssociateTool(AgentCaseReviewWriteService service) {
        return tool("metersphere.case_review.associate_cases", "Associate cases to review", AgentTokenScope.REVIEW_WRITE, false,
                dtoSchema(AgentCaseReviewAssociateRequest.class),
                args -> {
                    service.associate(convert(args, AgentCaseReviewAssociateRequest.class));
                    return Map.of("ok", true);
                });
    }

    @Bean
    public AgentMcpToolHandler caseReviewGetTool(AgentCaseReviewWriteService service) {
        return tool("metersphere.case_review.get", "Get case review detail", AgentTokenScope.FUNCTIONAL_READ, true,
                objectSchema(Map.of("reviewId", stringSchema()), List.of("reviewId")),
                args -> service.get(requiredString(args, "reviewId")));
    }

    @Bean
  public AgentMcpToolHandler businessAssetSearchTool(
      io.metersphere.agent.service.BusinessKnowledgeService service) {
    return tool(
        "metersphere.business_asset.search",
        "Read organization-global business understanding before exploration. sourceProjectId"
            + " (legacy projectId) is an authorized organization context and Token whitelist hint;"
            + " it does not filter contents. Same module or flow operations belong to one document"
            + " with branches.",
        AgentTokenScope.BUSINESS_ASSET_READ,
        true,
        globalAssetSchema(
            objectSchema(
                Map.of("projectId", stringSchema(), "keyword", stringSchema()),
                List.of("projectId"))),
        args ->
            service.list(
                requiredString(globalAssetContext(args), "projectId"),
                Objects.toString(args.get("keyword"), ""),
                false));
  }

  @Bean
  public AgentMcpToolHandler businessAssetGetTool(
      io.metersphere.agent.service.BusinessKnowledgeService service) {
    return tool(
        "metersphere.business_asset.get",
        "Read immutable business understanding versions and current version pointer.",
        AgentTokenScope.BUSINESS_ASSET_READ,
        true,
        globalAssetSchema(
            objectSchema(
                Map.of("projectId", stringSchema(), "assetId", stringSchema()),
                List.of("projectId", "assetId"))),
        args ->
            service.detail(
                requiredString(globalAssetContext(args), "projectId"),
                requiredString(args, "assetId")));
  }

  @Bean
  public AgentMcpToolHandler businessAssetUploadTool(
      io.metersphere.agent.service.BusinessKnowledgeService service,
      jakarta.validation.Validator validator) {
    return tool(
        "metersphere.business_asset.upload",
        "Publish schema3 document knowledge with a maintained title and seven ordered business chapters, using baseVersion CAS and stable requestId. Legacy schema1/schema2 uploads are isolated drafts and do not replace current knowledge. Actual execution inputs and outcomes belong to reuse records; reject secret values instead of encrypting them. Business asset writes require no facts key.",
        AgentTokenScope.BUSINESS_ASSET_WRITE,
        false,
        businessUploadSchema(),
        args -> service.upload(globalAssetContext(args)));
  }

  private static Map<String,Object> businessUploadSchema() {
    var schema=new LinkedHashMap<>(globalAssetSchema(dtoSchema(io.metersphere.agent.dto.BusinessAssetSubmission.class)));
    @SuppressWarnings("unchecked") var original=(Map<String,Object>)schema.get("properties");
    var fields=new LinkedHashMap<>(original);
    fields.put("schemaVersion",Map.of("type","string","enum",List.of("1.0","2.0","3.0")));
    for(String key:List.of("requestId","idempotencyKey","draftId"))fields.put(key,AgentMcpToolSchemas.string(1,128));
    fields.put("knowledge",Map.of("type","object"));fields.put("baseVersion",Map.of("type","integer","minimum",0));fields.put("expectedRevision",Map.of("type","integer","minimum",0));
    fields.put("source",objectSchema(Map.of("taskId",AgentMcpToolSchemas.string(1,64),"executorId",AgentMcpToolSchemas.string(1,64)),List.of("taskId","executorId")));
    fields.put("stableRuleJustifications",Map.of("type","array","items",objectSchema(Map.of("path",stringSchema(),"reason",stringSchema()),List.of("path","reason"))));
    schema.put("properties",fields);schema.put("required",List.of("schemaVersion"));
    schema.put("allOf",List.of(Map.of("anyOf",List.of(Map.of("required",List.of("requestId")),Map.of("required",List.of("idempotencyKey")))),Map.of("oneOf",List.of(Map.of("properties",Map.of("schemaVersion",Map.of("enum",List.of("3.0"))),"required",List.of("knowledge","baseVersion","source")),Map.of("properties",Map.of("schemaVersion",Map.of("enum",List.of("2.0"))),"required",List.of("knowledge","baseVersion")),Map.of("properties",Map.of("schemaVersion",Map.of("enum",List.of("1.0"))))))));return schema;
  }

  @Bean
    public AgentMcpToolHandler externalExecutorConnectTool(io.metersphere.agent.service.ExternalExecutorService service) {
        return tool("metersphere.executor.connect", "Connect an external executor and pin business understanding versions. Execute independently; report progress and poll correction commands. No frozen actions or legacy lease required.", AgentTokenScope.BUSINESS_ASSET_WRITE, false,
                objectSchema(Map.of("projectId",stringSchema(),"executorId",stringSchema(),"requestKey",stringSchema()),List.of("projectId","executorId","requestKey")),
                args -> service.connect(requiredString(args,"projectId"),requiredString(args,"executorId"),requiredString(args,"requestKey")));
    }
    @Bean
    public AgentMcpToolHandler externalExecutorEventsTool(io.metersphere.agent.service.ExternalExecutorService service) {
        return tool("metersphere.executor.event", "Report heartbeat, observation, deviation, failure or completion with stable stage and error category. Use unique requestKey and no secrets.", AgentTokenScope.BUSINESS_ASSET_WRITE, false,
                objectSchema(Map.of("projectId",stringSchema(),"sessionId",stringSchema(),"requestKey",stringSchema(),"type",stringSchema(),"stage",stringSchema(),"errorCategory",stringSchema(),"outcome",stringSchema(),"summary",Map.of("type","string","maxLength",2000),"evidenceId",stringSchema()),List.of("projectId","sessionId","requestKey","type","stage","errorCategory","outcome")),
                args -> { service.event(requiredString(args,"projectId"),requiredString(args,"sessionId"),requiredString(args,"requestKey"),requiredString(args,"type"),requiredString(args,"stage"),requiredString(args,"errorCategory"),requiredString(args,"outcome"),(String)args.get("summary"),(String)args.get("evidenceId"));return Map.of("recorded",true); });
    }
    @Bean
    public AgentMcpToolHandler externalExecutorCommandsTool(io.metersphere.agent.service.ExternalExecutorService service) {
        return tool("metersphere.executor.commands", "Poll corrections during execution. Apply pending instructions and report APPLIED or FAILED; never silently ignore deviations.", AgentTokenScope.BUSINESS_ASSET_READ, true,
                objectSchema(Map.of("projectId",stringSchema(),"sessionId",stringSchema()),List.of("projectId","sessionId")),args->service.commands(requiredString(args,"projectId"),requiredString(args,"sessionId")));
    }
    @Bean
    public AgentMcpToolHandler externalExecutorResponseTool(io.metersphere.agent.service.ExternalExecutorService service) {
        return tool("metersphere.executor.respond", "Persist correction response APPLIED or FAILED with a stable category; repeated identical responses are idempotent.", AgentTokenScope.BUSINESS_ASSET_WRITE, false,
                objectSchema(Map.of("projectId",stringSchema(),"sessionId",stringSchema(),"commandId",stringSchema(),"outcome",stringSchema(),"category",stringSchema()),List.of("projectId","sessionId","commandId","outcome","category")),
                args->{service.acknowledge(requiredString(args,"projectId"),requiredString(args,"sessionId"),requiredString(args,"commandId"),requiredString(args,"outcome"),requiredString(args,"category"));return Map.of("recorded",true);});
    }
    @Bean
    public AgentMcpToolHandler externalExecutorEvidenceTool(io.metersphere.agent.service.ExternalExecutorService service) {
        return tool("metersphere.executor.evidence", "Upload redacted PNG/JPEG evidence as Base64. Use returned evidenceId in business understanding branches. Maximum 2 MB; never upload passwords or unmasked private data.",AgentTokenScope.BUSINESS_ASSET_WRITE,false,
            objectSchema(Map.of("projectId",stringSchema(),"sessionId",stringSchema(),"requestKey",Map.of("type","string","minLength",1,"maxLength",128),"content",Map.of("type","string","minLength",1,"maxLength",2800000),"redacted",Map.of("type","boolean")),List.of("projectId","sessionId","requestKey","content","redacted")),
            args->service.uploadEvidence(requiredString(args,"projectId"),requiredString(args,"sessionId"),requiredString(args,"requestKey"),requiredString(args,"content"),Boolean.TRUE.equals(args.get("redacted"))));
    }
    @Bean
    public AgentMcpToolHandler externalExecutorContextTool(io.metersphere.agent.service.ExternalExecutorService service) {
        return tool("metersphere.executor.context.get","Read the pinned business understanding for this session, including actual versionNo to use as baseVersion when uploading updates.",AgentTokenScope.BUSINESS_ASSET_READ,true,
            objectSchema(Map.of("projectId",stringSchema(),"sessionId",stringSchema(),"assetId",stringSchema()),List.of("projectId","sessionId","assetId")),
            args->service.readContext(requiredString(args,"projectId"),requiredString(args,"sessionId"),requiredString(args,"assetId")));
    }
    @Bean
    public AgentMcpToolHandler externalExecutorContextRefreshTool(io.metersphere.agent.service.ExternalExecutorService service) {
        return tool("metersphere.executor.context.refresh","Explicitly replace a pinned understanding version after a business change. Requires expectedVersionId and reason; creates a correction notification and an audit event. Never silently switch context.",AgentTokenScope.BUSINESS_ASSET_WRITE,false,
            objectSchema(Map.of("projectId",stringSchema(),"sessionId",stringSchema(),"assetId",stringSchema(),"versionId",stringSchema(),"expectedVersionId",Map.of("type","string"),"reason",stringSchema()),List.of("projectId","sessionId","assetId","versionId","expectedVersionId","reason")),
            args->{service.refreshContext(requiredString(args,"projectId"),requiredString(args,"sessionId"),requiredString(args,"assetId"),requiredString(args,"versionId"),(String)args.get("expectedVersionId"),requiredString(args,"reason"));return Map.of("updated",true);});
    }

  private static Map<String, Object> globalAssetContext(Map<String, Object> args) {
    var copy = new LinkedHashMap<>(args);
    Object source = copy.remove("sourceProjectId");
    if (source != null) {
      if (copy.containsKey("projectId") && !source.equals(copy.get("projectId")))
        throw new MSException("AGENT_VALIDATION_ERROR");
      copy.put("projectId", source);
    }
    return copy;
  }

  @SuppressWarnings("unchecked")
  private static String catalogProject(Map<String,Object> args) {
      if (!(args.get("assetTypes") instanceof List<?> types) || types.isEmpty() || types.size()>11
              || new java.util.HashSet<>(types).size()!=types.size()
              || types.stream().anyMatch(value -> !(value instanceof String type) ||
                  !List.of("CASE","DOCUMENT","PLAN","DATASET","ENVIRONMENT","PAGE_OBJECT","BUSINESS_FLOW","COMMON_STEP","API_DEFINITION","EVIDENCE","BUG").contains(type)))
          throw new MSException("ASSET_CATALOG_TYPES_INVALID");
      if (args.containsKey("pageSize") || !(args.getOrDefault("limit",20) instanceof Number limit)
              || limit.doubleValue()!=limit.intValue() || limit.intValue()<1 || limit.intValue()>100)
          throw new MSException("ASSET_CATALOG_LIMIT_INVALID");
      return requiredString(globalAssetContext(args),"projectId");
  }

  private static Map<String, Object> globalAssetSchema(Map<String, Object> original) {
    var schema = new LinkedHashMap<>(original);
    var properties = new LinkedHashMap<>((Map<String, Object>) original.get("properties"));
    properties.put("sourceProjectId", stringSchema());
    schema.put("properties", properties);
    var required = new ArrayList<>((List<String>) original.getOrDefault("required", List.of()));
    required.remove("projectId");
    if (required.isEmpty()) schema.remove("required"); else schema.put("required", required);
    schema.put(
        "anyOf",
        List.of(
            Map.of("required", List.of("sourceProjectId")),
            Map.of("required", List.of("projectId"))));
    return schema;
  }

    private static AgentMcpToolHandler tool(String name, String description, String scope, boolean readOnly,
                                            Map<String, Object> inputSchema, Function<Map<String, Object>, Object> executor) {
        final com.github.fge.jsonschema.main.JsonSchema governanceSchema;
        if(name.startsWith("metersphere.business_asset.")||name.startsWith("metersphere.executor.")) {
            try {governanceSchema=com.github.fge.jsonschema.main.JsonSchemaFactory.byDefault().getJsonSchema(new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(inputSchema));}
            catch(com.github.fge.jsonschema.core.exceptions.ProcessingException invalid){throw new IllegalStateException("Business asset tool schema is invalid");}
        } else governanceSchema=null;
        Map<String, Object> annotations = new LinkedHashMap<>();
        annotations.put("scope", scope);
        annotations.put("readOnlyHint", readOnly);
        annotations.put("destructiveHint", name.contains(".cancel") || name.contains(".delete") || name.contains(".transition"));
        annotations.put("idempotentHint", true);
        annotations.put("openWorldHint", false);
        return new AgentMcpToolHandler() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return description;
            }

            @Override
            public String requiredScope() {
                return scope;
            }

            @Override
            public Map<String, Object> inputSchema() {
                return inputSchema;
            }

            @Override
            public Map<String,Object> outputSchema(){
                return outputEnvelope(resultSchemaFor(name));
            }

            @Override
            public Map<String, Object> annotations() {
                return annotations;
            }

            @Override
            public Object execute(Map<String, Object> arguments) {
                if(governanceSchema!=null&&!governanceSchema.validateUnchecked(new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(arguments)).isSuccess())throw new io.metersphere.agent.service.BusinessGovernanceException("GOVERNANCE_VALIDATION_ERROR","工具参数不符合协议，请检查字段类型、必填项和长度");
                return executor.apply(arguments == null ? Map.of() : arguments);
            }
        };
    }

    private static AgentMcpToolHandler terminalExecutionTool(String name, String outcome,
                                                              AgentTaskExecutionApplicationService service) {
        return tool(name, "Submit the terminal execution outcome.", AgentTokenScope.TASK_RESULT_WRITE, false,
                objectSchema(Map.of("leaseId", stringSchema(), "leaseToken", stringSchema(), "reason", stringSchema()),
                        List.of("leaseId", "leaseToken")),
                args -> {
                    AgentRunnerLeaseCompleteRequest request = new AgentRunnerLeaseCompleteRequest();
                    request.setOutcome(outcome);
                    request.setReason((String) args.get("reason"));
                    service.complete(requiredString(args, "leaseId"), requiredString(args, "leaseToken"), request);
                    return Map.of("ok", true);
                });
    }

    private static Map<String,Object> associationSchema(boolean submit) {
        Map<String,Object> properties=new LinkedHashMap<>();
        var ids=Map.of("type","array","minItems",1,"maxItems",50,"uniqueItems",true,"items",AgentMcpToolSchemas.string(1,64));
        properties.put("projectId",AgentMcpToolSchemas.string(1,64));
        properties.put("targetType",Map.of("type","string","enum",List.of("PLAN","REVIEW")));
        properties.put("targetId",AgentMcpToolSchemas.string(1,64));
        properties.put("caseIds",ids);
        if(submit) {
            properties.put("requestId",AgentMcpToolSchemas.string(1,128));
            properties.put("revision",AgentMcpToolSchemas.string(64,64));
            properties.put("confirm",Map.of("type","boolean","enum",List.of(true)));
        }
        var required=List.copyOf(properties.keySet());
        properties.put("reviewers",ids);
        return objectSchema(properties,required);
    }

    @Bean public AgentMcpToolHandler caseAssociationPreview(AgentCaseAssociationService service) {
        return tool("metersphere.case_association.preview","Preview 1–50 case links for one PLAN or REVIEW. Reviewers only for REVIEW.",
                AgentTokenScope.FUNCTIONAL_READ,true,associationSchema(false),
                args->ExecutionFlowDiagnostics.invoke(args,"ASSOCIATION_PREVIEW",()->service.preview(args)));
    }

    @Bean public AgentMcpToolHandler caseAssociationBatch(AgentCaseAssociationService service) {
        return tool("metersphere.case_association.batch","Confirm preview using identical inputs, revision and stable requestId. Per-item commits. Read receipt before retrying interrupted submissions.",
                AgentTokenScope.FUNCTIONAL_READ,false,associationSchema(true),
                args->ExecutionFlowDiagnostics.invoke(args,"ASSOCIATION_BATCH",()->service.submit(args)));
    }

    @Bean public AgentMcpToolHandler caseAssociationReceipt(AgentCaseAssociationService service) {
        return tool("metersphere.case_association.receipt","Read original item outcomes and current links by projectId and requestId with the same token. PENDING means retry identical batch.",
                AgentTokenScope.FUNCTIONAL_READ,true,
                objectSchema(Map.of("projectId",AgentMcpToolSchemas.string(1,64),"requestId",AgentMcpToolSchemas.string(1,128)),List.of("projectId","requestId")),
                args->ExecutionFlowDiagnostics.invoke(args,"ASSOCIATION_RECEIPT",()->service.receipt(args)));
    }
    private static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
        return Map.of("type", "object", "properties", properties, "required", required, "additionalProperties", false);
    }

    private static Map<String, Object> stringSchema() {
        return Map.of("type", "string");
    }

    private static Map<String,Object> outputEnvelope(Map<String,Object> resultSchema){return objectSchema(Map.of("result",resultSchema),List.of("result"));}
    private static Map<String,Object> resultSchemaFor(String name){
        if("metersphere.asset.catalog.search".equals(name))return objectSchema(Map.of(
                "items",Map.of("type","array","items",Map.of("type","object")),
                "nextCursor",Map.of("type",List.of("string","null")),"hasMore",Map.of("type","boolean"),"traceId",stringSchema()),List.of("items","nextCursor","hasMore","traceId"));
        if("metersphere.execution.result.get".equals(name))return objectSchema(Map.of("taskId",stringSchema(),"status",stringSchema(),"verdict",stringSchema(),"verdictReason",stringSchema(),"traceId",stringSchema()),List.of("taskId","status","verdict","verdictReason","traceId"));
        if("metersphere.writeback.status.get".equals(name))return objectSchema(Map.of("taskId",stringSchema(),"writebackStatus",stringSchema(),"artifactStatus",stringSchema(),"traceId",stringSchema()),List.of("taskId","writebackStatus","artifactStatus","traceId"));
        if(name.endsWith(".list"))return Map.of("type","array","items",Map.of("type","object"));
        if(name.endsWith(".delete")||name.endsWith(".associate_cases")||name.endsWith(".relate")||name.endsWith(".unrelate"))return objectSchema(Map.of("ok",Map.of("type","boolean")),List.of("ok"));
        return Map.of("type","object");
    }

    private static int cursorPage(Map<String,Object> args){String cursor=(String)args.get("cursor");if(StringUtils.isBlank(cursor))return 1;try{int page=Integer.parseInt(cursor);if(page<1)throw new NumberFormatException();return page;}catch(NumberFormatException ex){throw new MSException("INVALID_CURSOR");}}
    private static Map<String,Object> pageResponse(Pager<? extends List<?>> page){boolean more=page.getCurrent()*page.getPageSize()<page.getTotal();Map<String,Object> result=new LinkedHashMap<>();result.put("items",page.getList());result.put("nextCursor",more?String.valueOf(page.getCurrent()+1):null);result.put("hasMore",more);result.put("traceId",UUID.randomUUID().toString());return result;}

    private static Map<String,Object> leasedSchema(Class<?> type, List<String> leaseFields) {
        Map<String,Object> base=dtoSchema(type);
        Map<String,Object> properties=new LinkedHashMap<>((Map<String,Object>)base.get("properties"));
        List<String> required=new java.util.ArrayList<>((List<String>)base.get("required"));
        for(String field:leaseFields){properties.put(field,stringSchema());required.add(field);}
        return objectSchema(properties,required.stream().distinct().toList());
    }

    private static Map<String,Object> dtoSchema(Class<?> type) {
        Map<String,Object> properties=new LinkedHashMap<>();
        List<String> required=new java.util.ArrayList<>();
        for(Class<?> current=type;current!=null&&current!=Object.class;current=current.getSuperclass()){
            for(Field field:current.getDeclaredFields()){
                if(java.lang.reflect.Modifier.isStatic(field.getModifiers())||field.isSynthetic()||field.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonIgnore.class))continue;
                Map<String,Object> schema=new LinkedHashMap<>(fieldSchema(field.getGenericType()));
                if(type == AgentBugUpdateRequest.class && field.getName().equals("expectedResolveTime")) { schema.put("type", List.of("integer", "null")); schema.put("minimum", 0); schema.put("maximum",253402271999999L); }
                var requestPattern=field.getAnnotation(jakarta.validation.constraints.Pattern.class);
                if(requestPattern!=null)schema.put("pattern",requestPattern.regexp());
                Size size=field.getAnnotation(Size.class);
                if(size!=null){
                    if(CharSequence.class.isAssignableFrom(field.getType())){schema.put("minLength",size.min());schema.put("maxLength",size.max());}
                    else if(field.getType().isArray()||java.util.Collection.class.isAssignableFrom(field.getType())){schema.put("minItems",size.min());schema.put("maxItems",size.max());}
                }
                Min min=field.getAnnotation(Min.class);if(min!=null)schema.put("minimum",min.value());
                Max max=field.getAnnotation(Max.class);if(max!=null)schema.put("maximum",max.value());
                properties.putIfAbsent(field.getName(),schema);
                if(field.isAnnotationPresent(NotBlank.class)||field.isAnnotationPresent(NotNull.class)||field.isAnnotationPresent(NotEmpty.class))required.add(field.getName());
            }
        }
        return objectSchema(properties,required.stream().distinct().toList());
    }

    private static Map<String,Object> fieldSchema(Type type){
        if(type instanceof ParameterizedType parameterized){
            Class<?> raw=(Class<?>)parameterized.getRawType();
            if(java.util.Collection.class.isAssignableFrom(raw))return Map.of("type","array","items",fieldSchema(parameterized.getActualTypeArguments()[0]));
            if(Map.class.isAssignableFrom(raw))return Map.of("type","object","additionalProperties",
                    parameterized.getActualTypeArguments()[1] == Object.class ? true : fieldSchema(parameterized.getActualTypeArguments()[1]));
        }
        if(type instanceof Class<?> clazz){
            if(clazz==io.metersphere.functional.planreview.PlanReviewSettings.class)return objectSchema(Map.of(
                    "name",Map.of("type","string","minLength",1,"maxLength",255),
                    "moduleId",Map.of("type","string","minLength",1,"maxLength",50),
                    "reviewers",Map.of("type","array","minItems",1,"uniqueItems",true,"items",Map.of("type","string","minLength",1,"maxLength",50)),
                    "reviewPassRule",Map.of("type","string","enum",List.of("SINGLE","MULTIPLE")),
                    "followPlanName",Map.of("type","boolean")),List.of("name","moduleId","reviewers","reviewPassRule"));
            if(clazz==String.class||clazz==Character.class||clazz==char.class)return stringSchema();
            if(clazz==Boolean.class||clazz==boolean.class)return Map.of("type","boolean");
            if(Number.class.isAssignableFrom(clazz)||clazz.isPrimitive())return Map.of("type",(clazz==Float.class||clazz==Double.class||clazz==float.class||clazz==double.class)?"number":"integer");
            if(clazz.isEnum())return Map.of("type","string","enum",java.util.Arrays.stream(clazz.getEnumConstants()).map(Object::toString).toList());
            if(clazz.isArray())return Map.of("type","array","items",fieldSchema(clazz.getComponentType()));
            return dtoSchema(clazz);
        }
        return Map.of();
    }

    private static <T> T convert(Map<String, Object> arguments, Class<T> clazz) {
        try {
            if(clazz == AgentBugUpdateRequest.class) AgentBugUpdateRequest.validateExpectedResolveTime(arguments);
            return JSON.parseObject(JSON.toJSONString(arguments), clazz);
        } catch (Exception invalid) {
            throw new MSException("AGENT_VALIDATION_ERROR");
        }
    }

    private static String requiredString(Map<String, Object> arguments, String key) {
        Object raw = arguments.get(key);
        if (!(raw instanceof String value) || StringUtils.isBlank(value)) {
            throw new MSException("AGENT_VALIDATION_ERROR");
        }
        return (String) raw;
    }

    private static List<String> stringList(Map<String, Object> arguments, String key) {
        Object value = arguments.get(key);
        if (!(value instanceof Collection<?> collection) || collection.isEmpty()) {
            throw new MSException("Missing required argument: " + key);
        }
        return collection.stream().map(String::valueOf).toList();
    }

    private static int optionalInt(Map<String, Object> arguments, String key, int defaultValue) {
        Object value = arguments.get(key);
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        return Integer.parseInt(String.valueOf(value));
    }
    private static Long optionalLong(Map<String,Object> arguments,String key){Object value=arguments.get(key);if(value==null)return null;if(value instanceof Number number)return number.longValue();try{return Long.parseLong(String.valueOf(value));}catch(NumberFormatException ex){throw new MSException("INVALID_"+key.toUpperCase());}}

    private static boolean optionalBool(Map<String, Object> arguments, String key, boolean defaultValue) {
        Object value = arguments.get(key);
        if (value == null) {
            return defaultValue;
        }
        return BooleanUtils.toBoolean(String.valueOf(value));
    }
    @Bean
    public AgentMcpToolHandler organizationMemberLookup(io.metersphere.agent.service.AgentOrganizationMemberService service) {
        return tool("metersphere.organization.members.lookup",
                "Exact organization member name lookup. For AMBIGUOUS ask the user to choose, then recheck selectedUserId. Restricted tokens require sourceProjectId.",
                AgentTokenScope.PROJECT_READ,true,
                objectSchema(Map.of("organizationId",AgentMcpToolSchemas.string(1,64),
                        "name",AgentMcpToolSchemas.string(1,128),"sourceProjectId",AgentMcpToolSchemas.string(1,64),
                        "selectedUserId",AgentMcpToolSchemas.string(1,64),
                        "page",Map.of("type","integer","minimum",1,"maximum",10000)),List.of("organizationId","name")),
                service::lookup);
    }
    @Bean public AgentMcpToolHandler inspectproject_members_list(io.metersphere.agent.service.AgentProjectInspectionService service) {
        return tool("metersphere.project.members.list","List project members without contact details.",AgentTokenScope.PROJECT_READ,true,
            objectSchema(Map.of("projectId",stringSchema(),"page",Map.of("type","integer","minimum",1,"maximum",10000)),List.of("projectId")),
            args -> service.inspect("project.members.list",args));
    }
    @Bean public AgentMcpToolHandler inspectproject_version_list(io.metersphere.agent.service.AgentProjectInspectionService service) {
        return tool("metersphere.project.version.list","List project versions.",AgentTokenScope.PROJECT_READ,true,
            objectSchema(Map.of("projectId",stringSchema(),"page",Map.of("type","integer","minimum",1,"maximum",10000)),List.of("projectId")),
            args -> service.inspect("project.version.list",args));
    }
    @Bean public AgentMcpToolHandler inspectproject_permissions_get(io.metersphere.agent.service.AgentProjectInspectionService service) {
        return tool("metersphere.project.permissions.get","Inspect current user permissions for cases, reviews, plans, members and versions.",AgentTokenScope.PROJECT_READ,true,
            objectSchema(Map.of("projectId",stringSchema()),List.of("projectId")),
            args -> service.inspect("project.permissions.get",args));
    }
    @Bean public AgentMcpToolHandler inspecttest_plan_progress(io.metersphere.agent.service.AgentProjectInspectionService service) {
        return tool("metersphere.test_plan.progress","Count functional plan outcomes, including manual adjustments.",AgentTokenScope.PLAN_READ,true,
            objectSchema(Map.of("projectId",stringSchema(),"testPlanId",stringSchema()),List.of("projectId","testPlanId")),
            args -> service.inspect("test_plan.progress",args));
    }
    @Bean public AgentMcpToolHandler inspecttest_plan_failed_cases(io.metersphere.agent.service.AgentProjectInspectionService service) {
        return tool("metersphere.test_plan.failed.cases","List failed and blocked functional cases in a plan.",AgentTokenScope.PLAN_READ,true,
            objectSchema(Map.of("projectId",stringSchema(),"testPlanId",stringSchema(),"page",Map.of("type","integer","minimum",1,"maximum",10000)),List.of("projectId","testPlanId")),
            args -> service.inspect("test_plan.failed.cases",args));
    }
    @Bean public AgentMcpToolHandler inspecttest_plan_report_get(io.metersphere.agent.service.AgentProjectInspectionService service) {
        return tool("metersphere.test_plan.report.get","Read a plan report summary and pass rate.",AgentTokenScope.PLAN_READ,true,
            objectSchema(Map.of("projectId",stringSchema(),"testPlanId",stringSchema(),"reportId",stringSchema()),List.of("projectId","testPlanId","reportId")),
            args -> service.inspect("test_plan.report.get",args));
    }
    @Bean public AgentMcpToolHandler actiontest_plan_start(io.metersphere.agent.service.AgentPlanActions service) {
        return tool("metersphere.test_plan.start","Start serial plan execution and return report ID. This can run linked tests.",AgentTokenScope.PLAN_WRITE,false,
            objectSchema(Map.of("projectId",stringSchema(),"requestId",stringSchema(),"testPlanId",stringSchema(),"confirm",Map.of("type","boolean","enum",List.of(true))),List.of("projectId","requestId","testPlanId","confirm")),
            args -> service.execute("test_plan.start",args));
    }
    @Bean public AgentMcpToolHandler actiontest_plan_report_generate(io.metersphere.agent.service.AgentPlanActions service) {
        return tool("metersphere.test_plan.report.generate","Generate the current plan report with default layout.",AgentTokenScope.PLAN_WRITE,false,
            objectSchema(Map.of("projectId",stringSchema(),"requestId",stringSchema(),"testPlanId",stringSchema(),"confirm",Map.of("type","boolean","enum",List.of(true))),List.of("projectId","requestId","testPlanId","confirm")),
            args -> service.execute("test_plan.report.generate",args));
    }
    @Bean public AgentMcpToolHandler actiontest_plan_assignee_batch(io.metersphere.agent.service.AgentPlanActions service) {
        return tool("metersphere.test_plan.assignee.batch","Assign selected plan functional case relation IDs to one project member.",AgentTokenScope.PLAN_WRITE,false,
            objectSchema(Map.of("projectId",stringSchema(),"requestId",stringSchema(),"testPlanId",stringSchema(),"userId",stringSchema(),"confirm",Map.of("type","boolean","enum",List.of(true)),"testPlanCaseIds",Map.of("type","array","items",stringSchema(),"minItems",1,"maxItems",100,"uniqueItems",true)),List.of("projectId","requestId","testPlanId","userId","confirm","testPlanCaseIds")),
            args -> service.execute("test_plan.assignee.batch",args));
    }
    @Bean public AgentMcpToolHandler actioncase_review_submit(io.metersphere.agent.service.AgentPlanActions service) {
        return tool("metersphere.case_review.submit","Submit a PASS or UN_PASS review with a plain text comment.",AgentTokenScope.REVIEW_WRITE,false,
            objectSchema(Map.of("projectId",stringSchema(),"requestId",stringSchema(),"reviewId",stringSchema(),"caseId",stringSchema(),"confirm",Map.of("type","boolean","enum",List.of(true)),"status",Map.of("type","string","enum",List.of("PASS","UN_PASS")),"comment",AgentMcpToolSchemas.string(1,2000)),List.of("projectId","requestId","reviewId","caseId","confirm","status","comment")),
            args -> service.execute("case_review.submit",args));
    }
    @Bean public AgentMcpToolHandler inspectasset_health_check(io.metersphere.agent.service.AgentProjectInspectionService service) {
        return tool("metersphere.asset.health.check","Inspect metadata and unresolved references on this page. Unresolved can mean missing or inaccessible.",AgentTokenScope.AI_ASSET_READ,true,
            objectSchema(Map.of("projectId",stringSchema(),"assetType",stringSchema(),"assetId",stringSchema(),"page",Map.of("type","integer","minimum",1,"maximum",100)),List.of("projectId","assetType","assetId")),
            args -> service.inspect("asset.health.check",args));
    }
    @Bean public AgentMcpToolHandler inspectasset_duplicate_search(io.metersphere.agent.service.AgentProjectInspectionService service) {
        return tool("metersphere.asset.duplicate.search","Scan a page of published assets for identical hashes or names. Follow hasMore even for empty pages.",AgentTokenScope.AI_ASSET_READ,true,
            objectSchema(Map.of("projectId",stringSchema(),"assetType",stringSchema(),"assetId",stringSchema(),"page",Map.of("type","integer","minimum",1,"maximum",100)),List.of("projectId","assetType","assetId")),
            args -> service.inspect("asset.duplicate.search",args));
    }
    @Bean public AgentMcpToolHandler inspectasset_dependency_graph(io.metersphere.agent.service.AgentProjectInspectionService service) {
        return tool("metersphere.asset.dependency.graph","Read one hop of authorized asset dependencies. Follow hasMore for more edges.",AgentTokenScope.AI_ASSET_READ,true,
            objectSchema(Map.of("projectId",stringSchema(),"assetType",stringSchema(),"assetId",stringSchema(),"page",Map.of("type","integer","minimum",1,"maximum",100)),List.of("projectId","assetType","assetId")),
            args -> service.inspect("asset.dependency.graph",args));
    }
    @Bean public AgentMcpToolHandler finishPlanWithReport(io.metersphere.agent.service.AgentPlanActions service) {
        return tool("metersphere.test_plan.finish","Verify calculated completion and generate a closing report. Does not archive or force completion.",AgentTokenScope.PLAN_WRITE,false,
            objectSchema(Map.of("projectId",stringSchema(),"testPlanId",stringSchema(),"requestId",stringSchema(),"confirm",Map.of("type","boolean","enum",List.of(true))),List.of("projectId","testPlanId","requestId","confirm")),
            args -> service.execute("test_plan.finish",args));
    }
}
