package io.metersphere.agent.service;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import io.metersphere.agent.constants.AgentAttachmentPurpose;
import io.metersphere.agent.constants.AgentConstants;
import io.metersphere.agent.constants.AgentErrorCode;
import io.metersphere.agent.dto.AgentBugCreateRequest;
import io.metersphere.agent.dto.AgentBugDTO;
import io.metersphere.agent.dto.AgentBugRelateCaseRequest;
import io.metersphere.agent.dto.AgentBugSearchRequest;
import io.metersphere.agent.dto.AgentBugSearchResponse;
import io.metersphere.agent.dto.AgentBugUpdateRequest;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.agent.security.AgentTokenProjectAccess;
import io.metersphere.bug.domain.Bug;
import io.metersphere.bug.dto.request.BugEditRequest;
import io.metersphere.bug.dto.request.BugPageRequest;
import io.metersphere.bug.dto.request.BugTransitionRequest;
import io.metersphere.bug.dto.response.BugCustomFieldDTO;
import io.metersphere.bug.dto.response.BugDTO;
import io.metersphere.bug.dto.response.BugDetailDTO;
import io.metersphere.bug.dto.response.BugTransitionDTO;
import io.metersphere.bug.enums.BugAttachmentSourceType;
import io.metersphere.bug.mapper.BugMapper;
import io.metersphere.bug.service.BugAttachmentService;
import io.metersphere.bug.service.BugHistoryService;
import io.metersphere.bug.service.BugRelateCaseCommonService;
import io.metersphere.bug.service.BugService;
import io.metersphere.bug.service.BugWorkflowRuntimeService;
import io.metersphere.project.domain.Project;
import io.metersphere.project.mapper.ProjectMapper;
import io.metersphere.project.service.ProjectTemplateService;
import io.metersphere.functional.domain.FunctionalCase;
import io.metersphere.functional.mapper.FunctionalCaseMapper;
import io.metersphere.request.AssociateOtherCaseRequest;
import io.metersphere.sdk.constants.CaseType;
import io.metersphere.sdk.constants.TemplateScene;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import io.metersphere.system.domain.AgentTempAttachment;
import io.metersphere.system.domain.AgentToken;
import io.metersphere.system.dto.OperationHistoryDTO;
import io.metersphere.system.dto.request.OperationHistoryRequest;
import io.metersphere.system.dto.sdk.TemplateCustomFieldDTO;
import io.metersphere.system.dto.sdk.TemplateDTO;
import io.metersphere.system.utils.PageUtils;
import io.metersphere.system.utils.Pager;
import io.metersphere.system.utils.SessionUtils;
import jakarta.annotation.Resource;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@Transactional(rollbackFor = Exception.class)
public class AgentBugWriteService {
    @Resource private AgentBugImageService bugImages;
    @Resource private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Resource
    private BugService bugService;
    @Resource
    private BugMapper bugMapper;
    @Resource
    private BugRelateCaseCommonService bugRelateCaseCommonService;
    @Resource
    private BugAttachmentService bugAttachmentService;
    @Resource
    private BugHistoryService bugHistoryService;
    @Resource
    private ProjectTemplateService projectTemplateService;
    @Resource
    private ProjectMapper projectMapper;
    @Resource
    private AgentProjectService agentProjectService;
    @Resource
    private AgentTempAttachmentService agentTempAttachmentService;
    @Resource
    private AgentExecLogService agentExecLogService;
    @Resource
    private TestAssetVersionService testAssetVersionService;
    @Resource
    private FunctionalCaseMapper functionalCaseMapper;
    @Resource
    private BugWorkflowRuntimeService bugWorkflowRuntimeService;

    public AgentBugSearchResponse search(AgentBugSearchRequest request) {
        String projectId = resolveAndAssertProject(request.getProjectId());
        access.project(projectId, io.metersphere.sdk.constants.PermissionConstants.PROJECT_BUG_READ, false);
        BugPageRequest pageRequest = new BugPageRequest();
        pageRequest.setProjectId(projectId);
        pageRequest.setUseTrash(false);
        pageRequest.setCurrent(Math.max(request.getCurrent(), 1));
        pageRequest.setPageSize(AgentConstants.normalizePageSize(request.getPageSize()));
        if (StringUtils.isNotBlank(request.getQuery())) {
            pageRequest.initKeyword(request.getQuery().trim());
        }
        Map<String, List<String>> filter = new HashMap<>();
        if (CollectionUtils.isNotEmpty(request.getStatus())) {
            filter.put("status", request.getStatus());
        }
        if (CollectionUtils.isNotEmpty(request.getHandleUserIds())) {
            filter.put("handleUser", request.getHandleUserIds());
        }
        if (!filter.isEmpty()) {
            pageRequest.setFilter(filter);
        }

        Page<Object> page = PageHelper.startPage(pageRequest.getCurrent(), pageRequest.getPageSize(), "pos desc");
        List<BugDTO> bugs = bugService.list(pageRequest);
        var pager = PageUtils.setPageInfo(page, bugs);

        AgentBugSearchResponse response = new AgentBugSearchResponse();
        response.setTotal(pager.getTotal());
        response.setBugs(bugs.stream().map(this::toListDto).toList());
        return response;
    }

    public AgentBugDTO get(String bugId) {
        AgentBugDTO dto = getDetail(bugId);
        bugImages.addIndex(dto);
        return dto;
    }

    private AgentBugDTO getDetail(String bugId) {
        String userId = requireUserId();
        BugDetailDTO detail = bugService.get(bugId, userId, "zh_CN");
        assertProjectAllowed(detail.getProjectId());
        AgentBugDTO dto=toDetailDto(detail);
        Bug current=bugMapper.selectByPrimaryKey(bugId);
        if(current==null || Boolean.TRUE.equals(current.getDeleted()))throw new MSException("RESOURCE_NOT_FOUND");
        dto.setUpdateTime(current.getUpdateTime());
        return dto;
    }

    public BugTransitionDTO getTransitions(String projectId, String bugId) {
        requireBugInProject(projectId, bugId);
        return bugWorkflowRuntimeService.getTransitions(bugId);
    }

    public BugTransitionDTO transition(String projectId, String bugId, BugTransitionRequest request) {
        requireBugInProject(projectId, bugId);
        BugTransitionDTO result = bugWorkflowRuntimeService.transition(bugId, request);
        agentExecLogService.audit("BUG_TRANSITION", bugId, JSON.toJSONString(request));
        return result;
    }

    public Object getTemplate(String projectId, String templateId) {
        String resolvedProjectId = resolveAndAssertProject(projectId);
        access.project(resolvedProjectId,io.metersphere.sdk.constants.PermissionConstants.PROJECT_BUG_READ,false,
                io.metersphere.agent.constants.AgentTokenScope.BUG_READ,io.metersphere.agent.constants.AgentTokenScope.BUG_WRITE);
        TemplateDTO templateDTO = resolveTemplate(resolvedProjectId, templateId);
        boolean local = "Local".equalsIgnoreCase(applications.getPlatformName(resolvedProjectId));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", templateDTO.getId());
        view.put("name", templateDTO.getName());
        view.put("platformDefault", templateDTO.getPlatformDefault());
        List<Map<String, Object>> fields = new ArrayList<>();
        if (CollectionUtils.isNotEmpty(templateDTO.getCustomFields())) {
            for (TemplateCustomFieldDTO field : templateDTO.getCustomFields()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("fieldId", field.getFieldId());
                item.put("fieldName", field.getFieldName());
                item.put("type", field.getType());
                item.put("required", local && "status".equals(field.getFieldId()) ? false : field.getRequired());
                if (local && "status".equals(field.getFieldId())) item.put("serverOwnedOnCreate", true);
                item.put("defaultValue", field.getDefaultValue());
                item.put("options", field.getOptions());
                item.put("internalFieldKey", field.getInternalFieldKey());
                item.put("fieldKey", field.getFieldKey());
                fields.add(item);
            }
        }
        view.put("customFields", fields);
        var initial = new Bug(); initial.setPlatform("Local");
        if(local) bugWorkflowRuntimeService.bindPublishedWorkflow(initial);
        view.put("initialStatusId", initial.getStatus());
        view.put("workflowId", initial.getWorkflowId());
        view.put("workflowVersion", initial.getWorkflowVersion());
        return view;
    }

    public Object listHistory(String projectId, String bugId, Integer current, Integer pageSize) {
        Bug bug = requireBugInProject(projectId, bugId);
        OperationHistoryRequest request = new OperationHistoryRequest();
        request.setProjectId(bug.getProjectId());
        request.setSourceId(bug.getId());
        request.setCurrent(current == null || current < 1 ? 1 : current);
        request.setPageSize(AgentConstants.normalizePageSize(pageSize));
        Page<Object> page = PageHelper.startPage(request.getCurrent(), request.getPageSize(), "id desc");
        List<OperationHistoryDTO> list = bugHistoryService.list(request);
        Pager<List<OperationHistoryDTO>> pager = PageUtils.setPageInfo(page, list);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", pager.getTotal());
        result.put("list", list);
        return result;
    }

    @Resource private io.metersphere.project.service.ProjectApplicationService applications;
    @Resource private AgentOperationExecutor operations;
    @Resource private AgentBusinessAccess access;

    public AgentBugDTO create(AgentBugCreateRequest request) {
        return operations.execute("bug.create", request.getRequestId(), request, AgentBugDTO.class,
                () -> authorizeCreate(request.getProjectId()), () -> createInternal(request, requireUserId(), "AI"));
    }

    public String authorizeCreate(String projectId) {
        String resolved = resolveAndAssertProject(projectId);
        access.project(resolved, io.metersphere.sdk.constants.PermissionConstants.PROJECT_BUG_ADD, true,
                io.metersphere.agent.constants.AgentTokenScope.BUG_WRITE);
        return resolved;
    }

    public AgentBugDTO importRow(AgentBugCreateRequest request) {
        return createInternal(request, requireUserId(), "IMPORT");
    }

    public void validateCreate(AgentBugCreateRequest request) {
        if (StringUtils.isBlank(request.getTitle()) || request.getTitle().length() > 255
                || StringUtils.length(request.getDescription()) > 100000) throw new MSException("AGENT_VALIDATION_ERROR");
        String project = authorizeCreate(request.getProjectId());
        buildFieldsForCreate(project, resolveTemplate(project, request.getTemplateId()), request.getCustomFields(), requireUserId());
    }

    private List<BugCustomFieldDTO> buildFieldsForCreate(String project, TemplateDTO template, Map<String,String> values, String user) {
        if ("Local".equalsIgnoreCase(applications.getPlatformName(project))) return buildCreateFields(template, values, user);
        var fields = buildCustomFields(template, values, user); validateFieldValues(template, fields); return fields;
    }

    private List<BugCustomFieldDTO> buildCreateFields(TemplateDTO template, Map<String,String> values, String user) {
        Map<String,String> supplied = new HashMap<>(values == null ? Map.of() : values);
        if (StringUtils.isNotBlank(supplied.get("status"))) throw new MSException("BUG_INITIAL_STATUS_SERVER_OWNED");
        supplied.put("status", "");
        var known = template.getCustomFields().stream().map(f -> f.getFieldId()).collect(java.util.stream.Collectors.toSet());
        if (!known.containsAll(supplied.keySet())) throw new MSException("BUG_FIELD_VALUE_INVALID");
        var fields = buildCustomFields(template, supplied, user);
        validateFieldValues(template, fields);
        return fields;
    }

    private void validateFieldValues(TemplateDTO template, List<BugCustomFieldDTO> fields) {
        for (var field : fields) {
            var definition = template.getCustomFields().stream().filter(f -> f.getFieldId().equals(field.getId())).findFirst().orElseThrow();
            if ("status".equals(field.getId()) && StringUtils.isBlank(field.getValue())) continue;
            String value = field.getValue();
            if (Boolean.TRUE.equals(definition.getRequired()) && StringUtils.isBlank(value)) throw new MSException("BUG_REQUIRED_FIELD_MISSING");
            if (StringUtils.isBlank(value)) continue;
            if (definition.getOptions() == null || definition.getOptions().isEmpty()) {
                if (java.util.Set.of("SELECT", "MULTIPLE_SELECT", "MEMBER", "MULTIPLE_MEMBER").contains(definition.getType())) throw new MSException("BUG_FIELD_VALUE_INVALID");
                continue;
            }
            if (!java.util.Set.of("SELECT", "MULTIPLE_SELECT", "MEMBER", "MULTIPLE_MEMBER").contains(definition.getType())) continue;
            List<String> selected;
            try { selected = value.trim().startsWith("[") ? JSON.parseArray(value, String.class) : List.of(value.split(",")); }
            catch (Exception invalid) { throw new MSException("BUG_FIELD_VALUE_INVALID"); }
            if (java.util.Set.of("SELECT", "MEMBER").contains(definition.getType()) && selected.size() != 1) throw new MSException("BUG_FIELD_VALUE_INVALID");
            var allowed = definition.getOptions().stream().map(f -> f.getValue()).collect(java.util.stream.Collectors.toSet());
            if (selected == null || selected.isEmpty() || selected.stream().anyMatch(v -> !allowed.contains(v))) throw new MSException("BUG_FIELD_VALUE_INVALID");
        }
    }

    public AgentBugDTO createDraft(AgentBugCreateRequest request, String userId) {
        if (StringUtils.isBlank(userId)) throw new MSException("BUG_DRAFT_ACTOR_REQUIRED");
        List<String> tags=new ArrayList<>(request.getTags()==null?List.of():request.getTags());
        if(!tags.contains("AI_DRAFT"))tags.add("AI_DRAFT");request.setTags(tags);
        return createInternal(request,userId,"AI");
    }

    private AgentBugDTO createInternal(AgentBugCreateRequest request, String userId, String creationSource) {
        if (StringUtils.isBlank(request.getTitle()) || request.getTitle().length() > 255 || StringUtils.length(request.getDescription()) > 100000) throw new MSException("AGENT_VALIDATION_ERROR");
        String projectId = resolveAndAssertProject(request.getProjectId());
        request.setProjectId(projectId);
        Project project = requireProject(projectId);
        TemplateDTO templateDTO = resolveTemplate(projectId, request.getTemplateId());
        String templateId = templateDTO.getId();

        BugEditRequest editRequest = new BugEditRequest();
        editRequest.setProjectId(projectId);
        editRequest.setTitle(request.getTitle());
        editRequest.setDescription(StringUtils.defaultString(request.getDescription()));
        editRequest.setTemplateId(templateId);
        editRequest.setTags(request.getTags());
        editRequest.setCustomFields(buildFieldsForCreate(projectId, templateDTO, request.getCustomFields(), userId));
        if (StringUtils.isNotBlank(request.getCaseId())) {
            editRequest.setCaseId(request.getCaseId());
            editRequest.setCaseType(StringUtils.defaultIfBlank(request.getCaseType(), CaseType.FUNCTIONAL_CASE.getKey()));
            editRequest.setTestPlanId(request.getTestPlanId());
            editRequest.setTestPlanCaseId(request.getTestPlanCaseId());
        }

        Bug bug = bugService.addOrUpdateFromTrustedSource(editRequest, new ArrayList<>(), userId,
                project.getOrganizationId(), creationSource, request.getRequestId());
        attachTempFiles(bug.getId(), projectId, request.getAttachmentIds());
        relateAdditionalCases(projectId, bug.getId(), request.getAddCaseIds(), request.getCaseType());
        publishBugRelations(bug, request, userId);
        agentExecLogService.audit("BUG_CREATE", bug.getId(), JSON.toJSONString(request));

        AgentBugDTO dto = new AgentBugDTO();
        dto.setId(bug.getId());
        dto.setNum(bug.getNum());
        dto.setTitle(bug.getTitle());
        dto.setProjectId(bug.getProjectId());
        dto.setStatus(bug.getStatus());
        dto.setCaseId(request.getCaseId());
        return dto;
    }

    void publishBugRelations(Bug bug, AgentBugCreateRequest request, String userId) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("assetType", "BUG");
        snapshot.put("assetId", bug.getId());
        snapshot.put("name", bug.getTitle());
        snapshot.put("bugNumber", bug.getNum());
        snapshot.put("status", bug.getStatus());
        snapshot.put("description", StringUtils.defaultString(request.getDescription()));
        snapshot.put("handleUser", bug.getHandleUser());
        snapshot.put("tags", bug.getTags());
        Long sourceTime = bug.getUpdateTime() != null ? bug.getUpdateTime() : bug.getCreateTime();
        var bugVersion = testAssetVersionService.publish(bug.getProjectId(), "BUG", bug.getId(),
                sourceTime == null ? null : String.valueOf(sourceTime),
                JSON.toJSONString(snapshot), userId);
        List<String> caseIds = new ArrayList<>();
        if (StringUtils.isNotBlank(request.getCaseId())) caseIds.add(request.getCaseId());
        if (CollectionUtils.isNotEmpty(request.getAddCaseIds())) caseIds.addAll(request.getAddCaseIds());
        caseIds.stream().filter(StringUtils::isNotBlank).distinct().forEach(caseId -> {
            FunctionalCase functionalCase = functionalCaseMapper.selectByPrimaryKey(caseId);
            if (functionalCase == null || !StringUtils.equals(bug.getProjectId(), functionalCase.getProjectId())) return;
            String stableCaseId = StringUtils.defaultIfBlank(functionalCase.getRefId(), functionalCase.getId());
            var caseVersion = testAssetVersionService.publish(bug.getProjectId(), "CASE", stableCaseId,
                    functionalCase.getVersionId(), JSON.toJSONString(functionalCase), userId);
            testAssetVersionService.relate(bug.getProjectId(), "REPORTS", "CASE", stableCaseId,
                    caseVersion.getId(), "BUG", bug.getId(), bugVersion.getId(),
                    JSON.toJSONString(Map.of("source", "AGENT_BUG_CREATE")), userId);
        });
    }

    public AgentBugDTO update(AgentBugUpdateRequest request) {
        if (request.getExpectedResolveTime() != null && (request.getExpectedResolveTime() < 0 || request.getExpectedResolveTime() > 253402271999999L)) {
            throw new MSException("AGENT_VALIDATION_ERROR");
        }
        String projectId = resolveAndAssertProject(request.getProjectId());
        access.project(projectId,io.metersphere.sdk.constants.PermissionConstants.PROJECT_BUG_UPDATE,true);
        assertRemovalRelations(request.getBugId(),request.getRemoveRelationIds());
        String userId = requireUserId();
        request.setProjectId(projectId);
        Project project = requireProject(projectId);
        // Serialize against every database writer before reading the version and merged fields.
        var locked=jdbc.queryForList("SELECT id FROM bug WHERE id=? AND project_id=? AND deleted=0 FOR UPDATE",String.class,request.getBugId(),projectId);
        if(locked.size()!=1)throw AgentBusinessAccess.denied();
        BugDetailDTO existing = bugService.get(request.getBugId(), userId, "zh_CN");
        if (!StringUtils.equals(existing.getProjectId(), projectId)) {
            throw new MSException(AgentErrorCode.RESOURCE_PROJECT_MISMATCH, "缺陷不属于指定项目");
        }
        Bug existingBug = bugMapper.selectByPrimaryKey(request.getBugId());
        if (existingBug == null) {
            throw new MSException(AgentErrorCode.RESOURCE_NOT_FOUND, "缺陷不存在: " + request.getBugId());
        }
        if (request.getExpectedUpdateTime() != null && existingBug.getUpdateTime() != null
                && !request.getExpectedUpdateTime().equals(existingBug.getUpdateTime())) {
            throw new MSException(AgentErrorCode.VERSION_CONFLICT,
                    "缺陷已被他人更新，当前 updateTime=" + existingBug.getUpdateTime());
        }

        String templateId = StringUtils.defaultIfBlank(request.getTemplateId(), existing.getTemplateId());
        TemplateDTO templateDTO = resolveTemplate(projectId, templateId);

        BugEditRequest editRequest = new BugEditRequest();
        editRequest.setId(existing.getId());
        editRequest.setProjectId(projectId);
        editRequest.setTemplateId(templateId);
        editRequest.setTitle(StringUtils.defaultIfBlank(request.getTitle(), existing.getTitle()));
        editRequest.setDescription(request.getDescription() != null
                ? request.getDescription()
                : StringUtils.defaultString(existing.getDescription()));
        if (request.isExpectedResolveTimePresent()) {
            editRequest.setExpectedResolveTime(request.getExpectedResolveTime());
        }
        editRequest.setTags(request.getTags() != null ? request.getTags() : existing.getTags());

        Map<String, String> mergedCustom = new LinkedHashMap<>();
        if (CollectionUtils.isNotEmpty(existing.getCustomFields())) {
            for (BugCustomFieldDTO field : existing.getCustomFields()) {
                if (field != null && StringUtils.isNotBlank(field.getId()) && field.getValue() != null) {
                    mergedCustom.put(field.getId(), String.valueOf(field.getValue()));
                }
            }
        }
        if (request.getCustomFields() != null) {
            mergedCustom.putAll(request.getCustomFields());
        }
        editRequest.setCustomFields(buildCustomFields(templateDTO, mergedCustom, userId));

        Bug bug = bugService.addOrUpdate(editRequest, new ArrayList<>(), userId, project.getOrganizationId(), true);
        if(existingBug.getUpdateTime()!=null && existingBug.getUpdateTime()<Long.MAX_VALUE) {
            jdbc.update("UPDATE bug SET update_time=GREATEST(update_time,?) WHERE id=?",existingBug.getUpdateTime()+1,bug.getId());
        }
        attachTempFiles(bug.getId(), projectId, request.getAttachmentIds());
        relateAdditionalCases(projectId, bug.getId(), request.getAddCaseIds(), null);
        if (CollectionUtils.isNotEmpty(request.getRemoveRelationIds())) {
            for (String relationId : request.getRemoveRelationIds()) {
                bugRelateCaseCommonService.unRelate(relationId);
            }
        }
        agentExecLogService.audit("BUG_UPDATE", bug.getId(), JSON.toJSONString(request));
        return getDetail(bug.getId());
    }

    public void relateCase(AgentBugRelateCaseRequest request) {
        String projectId = resolveAndAssertProject(request.getProjectId());
        access.project(projectId,io.metersphere.sdk.constants.PermissionConstants.PROJECT_BUG_UPDATE,true);
        String userId = requireUserId();
        requireBugInProject(projectId, request.getBugId());
        AssociateOtherCaseRequest associate = new AssociateOtherCaseRequest();
        associate.setProjectId(projectId);
        associate.setSourceId(request.getBugId());
        associate.setSourceType(StringUtils.defaultIfBlank(request.getCaseType(), CaseType.FUNCTIONAL_CASE.getKey()));
        associate.setSelectIds(request.getCaseIds());
        associate.setSelectAll(false);
        bugRelateCaseCommonService.relateCase(associate, false, userId);
        agentExecLogService.audit("BUG_RELATE_CASE", request.getBugId(), JSON.toJSONString(request));
    }

    private void assertRemovalRelations(String bugId,List<String> relationIds) {
        if(relationIds==null || relationIds.isEmpty())return;
        if(relationIds.size()>100 || relationIds.stream().anyMatch(StringUtils::isBlank)
                || relationIds.stream().distinct().count()!=relationIds.size())throw new MSException("AGENT_VALIDATION_ERROR");
        var parameters=new ArrayList<Object>();parameters.add(bugId);parameters.addAll(relationIds);
        String placeholders=String.join(",",java.util.Collections.nCopies(relationIds.size(),"?"));
        Long count=jdbc.queryForObject("SELECT COUNT(*) FROM bug_relation_case WHERE bug_id=? AND id IN ("+placeholders+")",Long.class,parameters.toArray());
        if(count==null || count!=relationIds.size())throw AgentBusinessAccess.denied();
    }

    public void unrelateCase(String relationId) {
        if (StringUtils.isBlank(relationId)) {
            throw new MSException(AgentErrorCode.RESOURCE_NOT_FOUND, "relationId 不能为空");
        }
        bugRelateCaseCommonService.unRelate(relationId);
        agentExecLogService.audit("BUG_UNRELATE_CASE", relationId, relationId);
    }

    public List<Map<String,Object>> relationIds(AgentBugRelateCaseRequest request) {
        String projectId=resolveAndAssertProject(request.getProjectId());
        requireBugInProject(projectId,request.getBugId());
        if(request.getCaseIds()==null || request.getCaseIds().isEmpty() || request.getCaseIds().size()>100)
            throw new MSException("AGENT_VALIDATION_ERROR");
        var values=new ArrayList<Object>();values.add(request.getBugId());values.add(request.getCaseType());values.addAll(request.getCaseIds());
        String marks=String.join(",",java.util.Collections.nCopies(request.getCaseIds().size(),"?"));
        return jdbc.queryForList("SELECT id AS relationId,case_id AS caseId,bug_id AS bugId,case_type AS caseType "
                +"FROM bug_relation_case WHERE bug_id=? AND case_type=? AND case_id IN ("+marks+") ORDER BY id",values.toArray());
    }

    private void attachTempFiles(String bugId, String projectId, List<String> attachmentIds) {
        if (CollectionUtils.isEmpty(attachmentIds)) {
            return;
        }
        List<AgentTempAttachment> temps = agentTempAttachmentService.requireUsable(
                attachmentIds, projectId, AgentAttachmentPurpose.BUG_DETAIL);
        List<String> fileIds = agentTempAttachmentService.toFileIds(temps);
        bugAttachmentService.transferTmpFile(
                bugId, projectId, fileIds, SessionUtils.getUserId(), BugAttachmentSourceType.ATTACHMENT.name());
        agentTempAttachmentService.markLinked(temps);
    }

    private void relateAdditionalCases(String projectId, String bugId, List<String> addCaseIds, String caseType) {
        if (CollectionUtils.isEmpty(addCaseIds)) {
            return;
        }
        AgentBugRelateCaseRequest relateRequest = new AgentBugRelateCaseRequest();
        relateRequest.setProjectId(projectId);
        relateRequest.setBugId(bugId);
        relateRequest.setCaseIds(addCaseIds);
        relateRequest.setCaseType(StringUtils.defaultIfBlank(caseType, CaseType.FUNCTIONAL_CASE.getKey()));
        relateCase(relateRequest);
    }

    private Bug requireBugInProject(String projectId, String bugId) {
        String resolvedProjectId = resolveAndAssertProject(projectId);
        Bug bug = bugMapper.selectByPrimaryKey(bugId);
        if (bug == null || Boolean.TRUE.equals(bug.getDeleted())) {
            throw new MSException(AgentErrorCode.RESOURCE_NOT_FOUND, "缺陷不存在: " + bugId);
        }
        if (!StringUtils.equals(bug.getProjectId(), resolvedProjectId)) {
            throw new MSException(AgentErrorCode.RESOURCE_PROJECT_MISMATCH, "缺陷不属于指定项目");
        }
        return bug;
    }

    private String resolveAndAssertProject(String projectId) {
        String resolved = agentProjectService.resolveProjectId(projectId);
        assertProjectAllowed(resolved);
        return resolved;
    }

    private void assertProjectAllowed(String projectId) {
        AgentToken token = AgentTokenContext.get();
        if (token != null && !AgentTokenProjectAccess.allows(token, projectId)) {
            throw new MSException(AgentErrorCode.PROJECT_NOT_ALLOWED, "Token 无权访问项目: " + projectId);
        }
    }

    private AgentBugDTO toListDto(BugDTO bug) {
        AgentBugDTO dto = new AgentBugDTO();
        dto.setId(bug.getId());
        dto.setNum(bug.getNum());
        dto.setTitle(bug.getTitle());
        dto.setProjectId(bug.getProjectId());
        dto.setStatus(bug.getStatus());
        dto.setStatusName(bug.getStatusName());
        dto.setHandleUser(bug.getHandleUser());
        dto.setHandleUserName(bug.getHandleUserName());
        dto.setCreateUser(bug.getCreateUser());
        dto.setCreateUserName(bug.getCreateUserName());
        dto.setCreateTime(bug.getCreateTime());
        dto.setUpdateTime(bug.getUpdateTime());
        dto.setDescription(bug.getDescription());
        dto.setTemplateId(bug.getTemplateId());
        dto.setTags(bug.getTags());
        dto.setRelationCaseCount(bug.getRelationCaseCount());
        return dto;
    }

    private AgentBugDTO toDetailDto(BugDetailDTO detail) {
        AgentBugDTO dto = new AgentBugDTO();
        dto.setId(detail.getId());
        dto.setNum(detail.getNum());
        dto.setTitle(detail.getTitle());
        dto.setExpectedResolveTime(detail.getExpectedResolveTime());
        dto.setProjectId(detail.getProjectId());
        dto.setStatus(detail.getStatus());
        dto.setHandleUser(detail.getHandleUser());
        dto.setHandleUserName(detail.getHandleUserName());
        dto.setCreateUser(detail.getCreateUser());
        dto.setCreateUserName(detail.getCreateUserName());
        dto.setCreateTime(detail.getCreateTime());
        dto.setDescription(detail.getDescription());
        dto.setTemplateId(detail.getTemplateId());
        dto.setTags(detail.getTags());
        dto.setRelationCaseCount((int) detail.getLinkCaseCount());
        if (CollectionUtils.isNotEmpty(detail.getCustomFields())) {
            Map<String, String> fields = new LinkedHashMap<>();
            for (BugCustomFieldDTO field : detail.getCustomFields()) {
                if (field != null && StringUtils.isNotBlank(field.getId()) && field.getValue() != null) {
                    fields.put(field.getId(), String.valueOf(field.getValue()));
                }
            }
            dto.setCustomFields(fields);
        }
        return dto;
    }

    private Project requireProject(String projectId) {
        Project project = projectMapper.selectByPrimaryKey(projectId);
        if (project == null) {
            throw new MSException(AgentErrorCode.PROJECT_NOT_FOUND, "项目不存在: " + projectId);
        }
        return project;
    }

    private TemplateDTO resolveTemplate(String projectId, String templateId) {
        String scene = TemplateScene.BUG.name();
        TemplateDTO templateDTO;
        if (StringUtils.isNotBlank(templateId)) {
            templateDTO = projectTemplateService.getTemplateDTOById(templateId, projectId, scene);
        } else {
            templateDTO = projectTemplateService.getDefaultTemplateDTO(projectId, scene);
            if (templateDTO == null || StringUtils.isBlank(templateDTO.getId())) {
                throw new MSException(AgentErrorCode.RESOURCE_NOT_FOUND, "项目未配置缺陷默认模板");
            }
        }
        return bugService.getTemplate(templateDTO.getId(), projectId, null, null, false, "zh_CN");
    }

    private List<BugCustomFieldDTO> buildCustomFields(TemplateDTO templateDTO, Map<String, String> customFields, String userId) {
        List<BugCustomFieldDTO> result = new ArrayList<>();
        if (templateDTO == null || CollectionUtils.isEmpty(templateDTO.getCustomFields())) {
            return result;
        }
        for (TemplateCustomFieldDTO field : templateDTO.getCustomFields()) {
            BugCustomFieldDTO dto = new BugCustomFieldDTO();
            dto.setId(field.getFieldId());
            dto.setName(field.getFieldName());
            dto.setType(field.getType());
            if (customFields != null && customFields.containsKey(field.getFieldId())) {
                dto.setValue(customFields.get(field.getFieldId()));
            } else if (field.getDefaultValue() != null) {
                String defaultValue = String.valueOf(field.getDefaultValue());
                if (StringUtils.contains(defaultValue, "CREATE_USER")) {
                    dto.setValue(userId);
                } else {
                    dto.setValue(defaultValue);
                }
            } else if (Boolean.TRUE.equals(field.getRequired())) {
                throw new MSException("BUG_REQUIRED_FIELD_MISSING");
            } else {
                continue;
            }
            result.add(dto);
        }
        return result;
    }

    private String requireUserId() {
        String userId = SessionUtils.getUserId();
        if (StringUtils.isBlank(userId)) {
            throw new MSException("无法解析 Agent Token 对应用户");
        }
        return userId;
    }
}
