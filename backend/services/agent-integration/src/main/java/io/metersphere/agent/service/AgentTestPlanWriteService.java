package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentTestPlanAssociateRequest;
import io.metersphere.agent.dto.AgentTestPlanCreateRequest;
import io.metersphere.agent.dto.AgentTestPlanDTO;
import io.metersphere.plan.domain.TestPlan;
import io.metersphere.plan.dto.request.TestPlanCreateRequest;
import io.metersphere.plan.dto.request.TestPlanFunctionalCaseAssociateRequest;
import io.metersphere.plan.mapper.TestPlanMapper;
import io.metersphere.plan.service.TestPlanFunctionalCaseService;
import io.metersphere.plan.service.TestPlanService;
import io.metersphere.sdk.constants.HttpMethodConstants;
import io.metersphere.sdk.constants.ModuleConstants;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import io.metersphere.system.dto.sdk.SessionUser;
import io.metersphere.system.utils.SessionUtils;
import jakarta.annotation.Resource;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(rollbackFor = Exception.class)
public class AgentTestPlanWriteService {
    @Resource
    private TestPlanService testPlanService;
    @Resource
    private TestPlanFunctionalCaseService testPlanFunctionalCaseService;
    @Resource
    private TestPlanMapper testPlanMapper;
    @Resource
    private AgentExecLogService agentExecLogService;

    @Resource private AgentOperationExecutor operations;
    @Resource private AgentBusinessAccess access;
    @Resource private jakarta.validation.Validator validator;
    @Resource private org.springframework.jdbc.core.JdbcTemplate jdbc;

    public AgentTestPlanDTO create(AgentTestPlanCreateRequest request) {
        if(request==null || !validator.validate(request).isEmpty())throw new MSException("AGENT_VALIDATION_ERROR");
        request.setAutomaticStatusUpdate(Boolean.TRUE.equals(request.getAutomaticStatusUpdate()));
        request.setRepeatCase(Boolean.TRUE.equals(request.getRepeatCase()));
        request.setPassThreshold(request.getPassThreshold()==null?100.0:request.getPassThreshold());
        request.setModuleId(StringUtils.defaultIfBlank(request.getModuleId(),ModuleConstants.DEFAULT_NODE_ID));
        if(request.getCaseIds()==null)request.setCaseIds(java.util.List.of());
        return operations.execute("test_plan.create",request.getRequestId(),request,AgentTestPlanDTO.class,
                ()->{
                    authorize(request.getProjectId(),null,io.metersphere.sdk.constants.PermissionConstants.TEST_PLAN_READ_ADD);
                    access.project(request.getProjectId(), "CASE_REVIEW:READ+ADD", true, io.metersphere.agent.constants.AgentTokenScope.REVIEW_WRITE);
                    if (!request.getCaseIds().isEmpty()) authorize(request.getProjectId(), null, io.metersphere.sdk.constants.PermissionConstants.TEST_PLAN_READ_ASSOCIATION);
                },()->createOnce(request));
    }
    private void authorize(String project,String plan,String permission) {
        access.project(project,permission,true,io.metersphere.agent.constants.AgentTokenScope.PLAN_WRITE);
        if(plan!=null) {
            TestPlan target=testPlanMapper.selectByPrimaryKey(plan);
            if(target==null || !project.equals(target.getProjectId()) || "ARCHIVED".equals(target.getStatus())) throw AgentBusinessAccess.denied();
        }
    }
    private void validateCases(String project,java.util.List<String> cases) {
        if(cases==null)return;
        for(int offset=0;offset<cases.size();offset+=100)access.cases(project,cases.subList(offset,Math.min(offset+100,cases.size())).stream().distinct().toList());
    }
    private AgentTestPlanDTO createOnce(AgentTestPlanCreateRequest request) {
        validateCases(request.getProjectId(),request.getCaseIds());
        String userId = requireUserId();
        SessionUser user = requireSessionUser();

        TestPlanCreateRequest createRequest = new TestPlanCreateRequest();
        createRequest.setRequestKey(request.getRequestId());
        createRequest.setReviewSettings(request.getReviewSettings());
        createRequest.setProjectId(request.getProjectId());
        createRequest.setName(request.getName());
        createRequest.setDescription(request.getDescription());
        createRequest.setModuleId(StringUtils.defaultIfBlank(request.getModuleId(), ModuleConstants.DEFAULT_NODE_ID));
        createRequest.setAutomaticStatusUpdate(Boolean.TRUE.equals(request.getAutomaticStatusUpdate()));
        createRequest.setRepeatCase(Boolean.TRUE.equals(request.getRepeatCase()));
        if (request.getPassThreshold() != null) {
            createRequest.setPassThreshold(request.getPassThreshold());
        }

        TestPlan plan = testPlanService.add(createRequest, userId,
                "/api/agent/v1/test-plan/create", HttpMethodConstants.POST.name());

        int associated = 0;
        if (CollectionUtils.isNotEmpty(request.getCaseIds())) {
            AgentTestPlanAssociateRequest associateRequest = new AgentTestPlanAssociateRequest();
            associateRequest.setProjectId(request.getProjectId());
            associateRequest.setTestPlanId(plan.getId());
            associateRequest.setCaseIds(request.getCaseIds());
            associate(associateRequest, user);
            associated = request.getCaseIds().size();
        }

        agentExecLogService.audit("TEST_PLAN_CREATE", plan.getId(), JSON.toJSONString(request));
        return toDto(plan, associated);
    }

    public void associate(AgentTestPlanAssociateRequest request) {
        if(request==null || !validator.validate(request).isEmpty())throw new MSException("AGENT_VALIDATION_ERROR");
        operations.execute("test_plan.associate_cases",request.getRequestId(),request,java.util.Map.class,
                ()->authorize(request.getProjectId(),request.getTestPlanId(),io.metersphere.sdk.constants.PermissionConstants.TEST_PLAN_READ_ASSOCIATION),()->{
                    validateCases(request.getProjectId(),request.getCaseIds());
                    associate(request,requireSessionUser());
                    agentExecLogService.audit("TEST_PLAN_ASSOCIATE",request.getTestPlanId(),JSON.toJSONString(request));
                    return java.util.Map.of("ok",true);
                });
    }

    private void associate(AgentTestPlanAssociateRequest request, SessionUser user) {
        TestPlanFunctionalCaseAssociateRequest associateRequest = new TestPlanFunctionalCaseAssociateRequest();
        associateRequest.setProjectId(request.getProjectId());
        associateRequest.setTestPlanId(request.getTestPlanId());
        associateRequest.setSelectIds(request.getCaseIds());
        associateRequest.setSelectAll(false);
        associateRequest.setCollectionId(request.getCollectionId());
        testPlanFunctionalCaseService.associateCases(associateRequest, user);
    }

    public AgentTestPlanDTO get(String id) {
        TestPlan plan = testPlanMapper.selectByPrimaryKey(id);
        if (plan == null) throw new MSException("RESOURCE_NOT_FOUND");
        access.project(plan.getProjectId(), io.metersphere.sdk.constants.PermissionConstants.TEST_PLAN_READ,
                false, io.metersphere.agent.constants.AgentTokenScope.PLAN_READ);
        Integer count=jdbc.queryForObject("SELECT COUNT(*) FROM plan_functional_case_effective r JOIN functional_case c ON c.id=r.functional_case_id AND c.deleted=0 JOIN project pr ON pr.id=c.project_id JOIN project_version pv ON pv.id=c.version_id JOIN test_plan_collection tc ON tc.id=r.test_plan_collection_id WHERE r.test_plan_id=?",Integer.class,id);
        return toDto(plan, count==null?0:count);
    }

    // Mutation callers have already checked their write permission; no hidden read-scope requirement.
    AgentTestPlanDTO getAuthorized(String id) {
        TestPlan plan = testPlanMapper.selectByPrimaryKey(id);
        if (plan == null) {
            throw new MSException("测试计划不存在: " + id);
        }
        return toDto(plan, null);
    }

    private AgentTestPlanDTO toDto(TestPlan plan, Integer associated) {
        AgentTestPlanDTO dto = new AgentTestPlanDTO();
        dto.setId(plan.getId());
        dto.setName(plan.getName());
        dto.setProjectId(plan.getProjectId());
        dto.setStatus(plan.getStatus());
        dto.setNum(plan.getNum());
        dto.setUpdateTime(plan.getUpdateTime());
        dto.setAssociatedCaseCount(associated);
        return dto;
    }

    private String requireUserId() {
        String userId = SessionUtils.getUserId();
        if (StringUtils.isBlank(userId)) {
            throw new MSException("无法解析 Agent Token 对应用户");
        }
        return userId;
    }

    private SessionUser requireSessionUser() {
        SessionUser user = SessionUtils.getUser();
        if (user == null) {
            throw new MSException("无法解析 Agent Token 会话用户");
        }
        return user;
    }
}
