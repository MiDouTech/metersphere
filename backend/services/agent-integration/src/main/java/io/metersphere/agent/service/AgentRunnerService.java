package io.metersphere.agent.service;

import io.metersphere.agent.constants.AgentExecutionStatus;
import io.metersphere.agent.constants.AgentExecutorChannel;
import io.metersphere.agent.dto.AgentExecutionAttemptDTO;
import io.metersphere.agent.dto.AgentExecutionCaseDTO;
import io.metersphere.agent.dto.AgentExecutionArtifactDTO;
import io.metersphere.agent.dto.AgentExecutionStepDTO;
import io.metersphere.agent.dto.AgentExecutionTaskDTO;
import io.metersphere.agent.dto.AgentRunnerDTO;
import io.metersphere.agent.dto.AgentRunnerHeartbeatRequest;
import io.metersphere.agent.dto.AgentRunnerEventsRequest;
import io.metersphere.agent.dto.AgentRunnerControlDTO;
import io.metersphere.agent.dto.AgentRunnerLeaseAssignmentDTO;
import io.metersphere.agent.dto.AgentRunnerLeaseCompleteRequest;
import io.metersphere.agent.dto.AgentRunnerLeaseDTO;
import io.metersphere.agent.dto.AgentRunnerPollRequest;
import io.metersphere.agent.dto.AgentRunnerRegisterRequest;
import io.metersphere.agent.dto.AgentRunnerRegisterResponse;
import io.metersphere.agent.dto.AgentRunnerTaskStateRequest;
import io.metersphere.agent.dto.AgentExecutionEventDTO;
import io.metersphere.agent.dto.AgentExecutionHealingDTO;
import io.metersphere.agent.dto.AgentCheckpointCreateRequest;
import io.metersphere.agent.mapper.AgentExecutionMapper;
import io.metersphere.agent.security.AgentSensitiveDataSanitizer;
import io.metersphere.project.domain.Project;
import io.metersphere.project.mapper.ProjectMapper;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.uid.IDGenerator;
import io.metersphere.system.utils.SessionUtils;
import io.metersphere.sdk.util.JSON;
import jakarta.annotation.Resource;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Value;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Transactional(rollbackFor = Exception.class)
public class AgentRunnerService {
    @jakarta.annotation.Resource private io.metersphere.agent.quality.GlobalQualityGate qualityGate;
    @Resource private AgentExecutionClaimSafetyService claimSafety;
    @Resource private AgentExecutionFinalizationService finalization;
    private static final String CONTRACT_VERSION = "v1";
    private static final long RUNNER_HEARTBEAT_STALE_MS = 90_000L;
    private static final Set<String> RUNNER_EVENT_TYPES = Set.of(
            "TASK_ACCEPTED", "BROWSER_READY", "LOGIN_REQUIRED", "CASE_STARTED", "STEP_STARTED",
            "ACTION_COMPLETED", "ASSERTION_FAILED", "HEALING_STARTED", "HEALING_COMPLETED",
            "STEP_COMPLETED", "CASE_COMPLETED", "RUNNER_FAILED", "TASK_EXECUTION_COMPLETED",
            "PAGE_ERROR", "CONSOLE_ERROR");
    private static final Set<String> ISOLATION_MODES = Set.of("UNDECLARED", "PROCESS", "CONTAINER", "VM");
    private static final Set<String> RUNNER_TYPES = Set.of("BROWSER", "API");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    @Resource
    private AgentExecutionMapper executionMapper;
    @Resource(name = "agentProjectService")
    private AgentProjectService projectService;
    @Resource
    private ProjectMapper projectMapper;
    @Resource
    private AgentBusinessAccess projectAccess;
    @Resource
    private AgentExecLogService execLogService;
    @Resource
    private AgentWebExecutionContractValidator contractValidator;
    @Resource
    private AgentExecutionWritebackService writebackService;
    @Resource
    private AgentHumanRequestService humanRequestService;
    @Resource
    private AgentExecutionCheckpointService checkpointService;
    @Resource
    private AgentRunnerLeaseAuthorizationService runnerLeaseAuthorizationService;
    @Resource
    private AgentTestDataLeaseService testDataLeaseService;
    @Value("${agent.execution.lease-ttl-ms:60000}")
    private long leaseTtlMs = 60_000L;
    @Value("${agent.execution.event-batch-size:100}")
    private int eventBatchSize = 100;
    @Value("${features.llm-ui-enabled:false}")
    private boolean llmEnabled;

    public AgentRunnerRegisterResponse register(AgentRunnerRegisterRequest request) {
        if (!CONTRACT_VERSION.equals(request.getContractVersion())) {
            throw new MSException("UNSUPPORTED_CONTRACT_VALUE: runner.contractVersion");
        }
        String userId = requireUserId();
        String organizationId = SessionUtils.getCurrentOrganizationId();
        if (StringUtils.isBlank(organizationId)) {
            throw new MSException("RUNNER_ORGANIZATION_REQUIRED");
        }
        List<String> projectIds = resolveApprovedProjects(request.getProjectIds(), organizationId, userId, true,
                PermissionConstants.AI_EXECUTION_ADMIN, "RUNNER_PROJECT_APPROVAL_REQUIRED");
        List<String> credentialProjectIds = resolveApprovedProjects(
                request.getCredentialProjectIds(), organizationId, userId, false,
                PermissionConstants.AI_CREDENTIAL_MANAGE, "RUNNER_CREDENTIAL_PROJECT_APPROVAL_REQUIRED");
        if (!projectIds.containsAll(credentialProjectIds)) {
            throw new MSException("RUNNER_CREDENTIAL_PROJECT_SCOPE_INVALID");
        }
        long now = System.currentTimeMillis();
        String token = "msrt_" + randomToken();
        AgentRunnerDTO runner = new AgentRunnerDTO();
        runner.setId(IDGenerator.nextStr());
        runner.setOrganizationId(organizationId);
        runner.setName(StringUtils.trim(request.getName()));
        runner.setRunnerVersion(StringUtils.trim(request.getRunnerVersion()));
        runner.setContractVersion(CONTRACT_VERSION);
        runner.setStatus("OFFLINE");
        runner.setOperatingSystem(StringUtils.trimToNull(request.getOperatingSystem()));
        String runnerType = StringUtils.upperCase(StringUtils.trim(request.getRunnerType()));
        if (!RUNNER_TYPES.contains(runnerType)) {
            throw new MSException("RUNNER_TYPE_INVALID");
        }
        runner.setRunnerType(runnerType);
        runner.setNetworkZone(normalizeNetworkZone(request.getNetworkZone()));
        runner.setBrowserCapabilities(normalizeDeclaredValues(
                request.getBrowserCapabilities(), "RUNNER_CAPABILITIES_INVALID"));
        runner.setBrowserTypes(normalizeDeclaredValues(request.getBrowserTypes(), "RUNNER_BROWSER_TYPES_INVALID"));
        runner.setEnvironmentLabels(StringUtils.trimToNull(request.getEnvironmentLabels()));
        String isolationMode = StringUtils.upperCase(StringUtils.defaultIfBlank(request.getIsolationMode(), "UNDECLARED"));
        if (!ISOLATION_MODES.contains(isolationMode)) {
            throw new MSException("RUNNER_ISOLATION_MODE_INVALID: only UNDECLARED/PROCESS/CONTAINER/VM are supported");
        }
        runner.setIsolationMode(isolationMode);
        runner.setAuthTokenHash(hash(token));
        runner.setMaxConcurrency(request.getMaxConcurrency() == null ? 1 : request.getMaxConcurrency());
        runner.setActiveCount(0);
        runner.setCreateTime(now);
        runner.setUpdateTime(now);
        runner.setCreateUser(userId);
        runner.setUpdateUser(userId);
        executionMapper.insertRunner(runner);
        Set<String> credentialProjects = new LinkedHashSet<>(credentialProjectIds);
        for (String projectId : projectIds) {
            executionMapper.insertRunnerProjectScope(runner.getId(), projectId,
                    credentialProjects.contains(projectId), userId, now);
        }
        execLogService.audit("AI_RUNNER_REGISTER", runner.getId(), "contractVersion=" + CONTRACT_VERSION
                + ";projectCount=" + projectIds.size() + ";credentialProjectCount=" + credentialProjectIds.size());

        AgentRunnerRegisterResponse response = new AgentRunnerRegisterResponse();
        response.setRunnerId(runner.getId());
        response.setRunnerToken(token);
        response.setContractVersion(CONTRACT_VERSION);
        response.setCreateTime(now);
        return response;
    }

    @Transactional(readOnly = true)
    public List<AgentRunnerDTO> list() {
        String organizationId = SessionUtils.getCurrentOrganizationId();
        if (StringUtils.isBlank(organizationId)) {
            throw new MSException("Unable to resolve current organization");
        }
        long now = System.currentTimeMillis();
        return executionMapper.selectRunnersByOrganization(organizationId, now, now - RUNNER_HEARTBEAT_STALE_MS);
    }

    public void heartbeat(String authorization, AgentRunnerHeartbeatRequest request) {
        AgentRunnerDTO runner = authenticate(authorization, request.getRunnerId());
        int active = request.getActiveCount() == null ? 0 : request.getActiveCount();
        if (active > runner.getMaxConcurrency()) {
            throw new MSException("RUNNER_CAPACITY_INVALID: activeCount exceeds maxConcurrency");
        }
        int updated = executionMapper.updateRunnerHeartbeat(runner.getId(), "ONLINE", active, System.currentTimeMillis());
        if (updated != 1) {
            throw new MSException("RUNNER_NOT_FOUND");
        }
    }

    private boolean supportsAssertionV2(AgentRunnerDTO runner){
        String capabilities=StringUtils.defaultString(runner.getBrowserCapabilities());
        try {return JSON.parseArray(capabilities,String.class).stream().anyMatch("ASSERTION_V2"::equalsIgnoreCase);}
        catch(Exception error){return java.util.Arrays.stream(capabilities.split(",")).map(String::trim).anyMatch("ASSERTION_V2"::equalsIgnoreCase);}
    }

    @io.metersphere.system.security.RequiresLlmFeature
    public AgentRunnerLeaseAssignmentDTO poll(String authorization, AgentRunnerPollRequest request) {
        AgentRunnerDTO runner = authenticate(authorization, request.getRunnerId());
        long now = System.currentTimeMillis();
        if (runner.getLastHeartbeatTime() == null || runner.getLastHeartbeatTime() < now - RUNNER_HEARTBEAT_STALE_MS) {
            throw new MSException("RUNNER_HEARTBEAT_STALE");
        }
        int activeLeases = executionMapper.countActiveRunnerLeases(runner.getId(), now);
        if (runner.getMaxConcurrency() != null && activeLeases >= runner.getMaxConcurrency()) {
            return null;
        }
        AgentExecutionTaskDTO task = executionMapper.selectQueuedTaskForRunner(runner.getOrganizationId(), runner.getId(), supportsAssertionV2(runner));
        if (task == null) {
            return null;
        }
        assertFrozenContract(task);
        claimSafety.requireClaimable(task);
        String leaseToken = "msrl_" + randomToken();
        AgentRunnerLeaseDTO lease = new AgentRunnerLeaseDTO();
        lease.setId(IDGenerator.nextStr());
        lease.setTaskId(task.getId());
        String executionId = IDGenerator.nextStr();
        String traceId = IDGenerator.nextStr();
        lease.setExecutionId(executionId);
        lease.setExecutorChannel(AgentExecutorChannel.MODEL_API_RUNNER);
        lease.setRunnerId(runner.getId());
        lease.setExecutorType("RUNNER");
        lease.setExecutorId(runner.getId());
        lease.setLeaseOwnerType("RUNNER");
        lease.setLeaseOwnerId(runner.getId());
        lease.setAttempt((task.getAttemptCount() == null ? 0 : task.getAttemptCount()) + 1);
        lease.setStatus("ACTIVE");
        lease.setLeaseTokenHash(hash(leaseToken));
        lease.setAcceptedTime(now);
        lease.setExpireTime(now + leaseTtlMs);
        lease.setLastHeartbeatTime(now);
        Long currentSequence = executionMapper.selectMaxEventSequence(task.getId());
        lease.setLastEventSequence(currentSequence == null ? 0L : currentSequence);
        lease.setCreateTime(now);
        lease.setUpdateTime(now);
        lease.setVersion(0);

        int assigned = executionMapper.assignExecutionLease(task.getId(), AgentExecutionStatus.QUEUED,
                task.getVersion() == null ? 0 : task.getVersion(), runner.getId(), lease.getId(),
                executionId, AgentExecutionStatus.PREPARING_BROWSER, now);
        if (assigned != 1) {
            throw new MSException("RUNNER_LEASE_CONFLICT: task already assigned");
        }
        AgentExecutionAttemptDTO attempt = new AgentExecutionAttemptDTO();
        attempt.setId(executionId);
        attempt.setTaskId(task.getId());
        attempt.setAttemptNo(lease.getAttempt());
        attempt.setExecutorChannel(AgentExecutorChannel.MODEL_API_RUNNER);
        attempt.setExecutorType("RUNNER");
        attempt.setExecutorId(runner.getId());
        attempt.setLeaseId(lease.getId());
        attempt.setStatus("CLAIMED");
        attempt.setTraceId(traceId);
        attempt.setStartTime(now);
        attempt.setCreateTime(now);
        attempt.setUpdateTime(now);
        attempt.setVersion(0);
        var qualityPolicy = qualityGate.bind(executionId, task.getId());
        executionMapper.insertExecutionAttempt(attempt);
        executionMapper.insertRunnerLease(lease);
        execLogService.audit("AI_RUNNER_LEASE_ASSIGNED", task.getId(), "runnerId=" + runner.getId());

        AgentRunnerLeaseAssignmentDTO response = new AgentRunnerLeaseAssignmentDTO();
        response.setQualityPolicy(qualityPolicy);
        response.setLeaseId(lease.getId());
        response.setLeaseToken(leaseToken);
        response.setExpireTime(lease.getExpireTime());
        response.setNextEventSequence(lease.getLastEventSequence() + 1);
        response.setTask(hydrate(task));
        response.getTask().setStatus(AgentExecutionStatus.PREPARING_BROWSER);
        response.getTask().setRunnerId(runner.getId());
        response.getTask().setRunnerLeaseId(lease.getId());
        response.getTask().setCurrentExecutionId(executionId);
        response.getTask().setVersion((task.getVersion() == null ? 0 : task.getVersion()) + 1);
        return response;
    }

    public void renewLease(String authorization, String leaseId) {
        AgentRunnerLeaseDTO lease = authenticateLease(authorization, leaseId);
        requireLeaseTaskActive(lease);
        long now = System.currentTimeMillis();
        int updated = executionMapper.renewRunnerLease(leaseId, lease.getRunnerId(),
                lease.getVersion() == null ? 0 : lease.getVersion(), now + leaseTtlMs, now);
        if (updated != 1) {
            throw new MSException("RUNNER_LEASE_CONFLICT");
        }
    }

    public AgentRunnerControlDTO control(String authorization, String leaseId) {
        AgentRunnerLeaseDTO lease = authenticateLease(authorization, leaseId);
        AgentExecutionTaskDTO task = executionMapper.selectTaskById(lease.getTaskId());
        if (task == null || !leaseId.equals(task.getRunnerLeaseId())) {
            throw new MSException("RUNNER_LEASE_TASK_MISMATCH");
        }
        String command = switch (task.getStatus()) {
            case AgentExecutionStatus.CANCELED -> "CANCEL";
            case AgentExecutionStatus.PAUSED -> "PAUSE";
            case AgentExecutionStatus.WAITING_LOGIN -> "WAIT_LOGIN";
            case AgentExecutionStatus.WAITING_HUMAN -> "WAIT_HUMAN";
            case AgentExecutionStatus.RUNNING -> "CONTINUE";
            default -> "NONE";
        };
        if (!llmEnabled && !AgentExecutionStatus.TERMINAL.contains(task.getStatus())
                && ("CONTINUE".equals(command) || "NONE".equals(command))) command = "PAUSE";
        return new AgentRunnerControlDTO(task.getStatus(), command, System.currentTimeMillis());
    }

    public void reportEvents(String authorization, AgentRunnerEventsRequest request) {
        if (request == null || StringUtils.isBlank(request.getLeaseId())
                || request.getEvents() == null || request.getEvents().isEmpty()) {
            throw new MSException("RUNNER_EVENT_REQUEST_INVALID");
        }
        AgentRunnerLeaseDTO lease = authenticateLease(authorization, request.getLeaseId());
        finalization.requireMutable(lease.getTaskId(),lease.getExecutionId());
        AgentExecutionTaskDTO activeTask = requireLeaseTaskActive(lease);
        if (request.getEvents().size() > eventBatchSize) {
            throw new MSException("RUNNER_EVENT_BATCH_TOO_LARGE");
        }
        long lastAccepted = lease.getLastEventSequence() == null ? 0L : lease.getLastEventSequence();
        long expected = lastAccepted + 1;
        Set<String> taskCaseIds = executionMapper.selectCasesByTaskId(lease.getTaskId()).stream()
                .map(AgentExecutionCaseDTO::getCaseId).collect(Collectors.toSet());
        List<AgentExecutionStepDTO> taskSteps = executionMapper.selectStepsByTaskId(lease.getTaskId());
        Map<String, String> stepCaseIds = taskSteps.stream()
                .collect(Collectors.toMap(AgentExecutionStepDTO::getId, AgentExecutionStepDTO::getCaseId));
        Map<String, String> stepExecutionCaseIds = taskSteps.stream()
                .collect(Collectors.toMap(AgentExecutionStepDTO::getId, AgentExecutionStepDTO::getExecutionCaseId));
        for (AgentExecutionEventDTO source : request.getEvents()) {
            if (source.getSequence() == null) {
                throw new MSException("RUNNER_EVENT_SEQUENCE_REQUIRED");
            }
            if (source.getSequence() <= lastAccepted) {
                continue;
            }
            if (source.getSequence() != expected) {
                throw new MSException("RUNNER_EVENT_SEQUENCE_GAP: expected " + expected);
            }
            if (!CONTRACT_VERSION.equals(source.getContractVersion())) {
                throw new MSException("UNSUPPORTED_CONTRACT_VALUE: event.contractVersion");
            }
            if (StringUtils.isBlank(source.getEventId()) || source.getEventId().length() > 64) {
                throw new MSException("RUNNER_EVENT_ID_INVALID");
            }
            String eventType = StringUtils.upperCase(StringUtils.trimToEmpty(source.getEventType()));
            if (!RUNNER_EVENT_TYPES.contains(eventType)) {
                throw new MSException("UNSUPPORTED_CONTRACT_VALUE: event.eventType");
            }
            validateEventScope(eventType, source.getCaseId(), source.getStepId(), taskCaseIds, stepCaseIds);
            AgentExecutionEventDTO event = new AgentExecutionEventDTO();
            event.setId(IDGenerator.nextStr());
            event.setContractVersion(CONTRACT_VERSION);
            event.setEventId(source.getEventId());
            event.setTaskId(lease.getTaskId());
            event.setExecutionId(lease.getExecutionId());
            event.setLeaseId(lease.getId());
            event.setCaseId(StringUtils.trimToNull(source.getCaseId()));
            event.setStepId(StringUtils.trimToNull(source.getStepId()));
            event.setAttempt(source.getAttempt() == null ? 0 : Math.max(0, Math.min(source.getAttempt(), 10)));
            event.setSequence(source.getSequence());
            long now = System.currentTimeMillis();
            event.setEventTime(source.getEventTime() == null || Math.abs(source.getEventTime() - now) > 86_400_000L
                    ? now : source.getEventTime());
            event.setLevel(normalizeEventLevel(source.getLevel()));
            event.setEventType(eventType);
            event.setActorType("EXTERNAL_MCP_AGENT".equals(lease.getExecutorChannel())
                    ? "EXTERNAL_MCP_AGENT" : "MODEL_API_RUNNER");
            event.setActorId(lease.getLeaseOwnerId());
            event.setToolName(StringUtils.defaultIfBlank(source.getToolName(), "execution.events.batch"));
            event.setRequestId(StringUtils.defaultIfBlank(source.getRequestId(), source.getEventId()));
            event.setTraceId(StringUtils.defaultIfBlank(source.getTraceId(), activeTask.getTraceId()));
            event.setMessage(StringUtils.abbreviate(sanitize(source.getMessage()), 2048));
            event.setArtifactIds(validateArtifacts(lease.getTaskId(), source.getArtifactIds()));
            event.setArtifactIdsJson(event.getArtifactIds().isEmpty() ? null : JSON.toJSONString(event.getArtifactIds()));
            event.setSanitizedMetadata(StringUtils.abbreviate(sanitize(source.getSanitizedMetadata()), 65_535));
            event.setPayload(StringUtils.abbreviate(sanitize(
                    StringUtils.defaultIfBlank(source.getPayload(), event.getSanitizedMetadata())), 65_535));
            event.setCreateUser("runner:" + lease.getRunnerId());
            executionMapper.insertEvent(event);
            applyRuntimeEvent(event, stepExecutionCaseIds);
            expected++;
        }
        if (expected == lastAccepted + 1) {
            return;
        }
        long lastSequence = expected - 1;
        int updated = executionMapper.updateLeaseEventSequence(lease.getId(), lease.getRunnerId(),
                lease.getVersion() == null ? 0 : lease.getVersion(), lastAccepted, lastSequence, System.currentTimeMillis());
        if (updated != 1) {
            throw new MSException("RUNNER_LEASE_CONFLICT");
        }
    }

    public void updateTaskState(String authorization, String leaseId, AgentRunnerTaskStateRequest request) {
        AgentRunnerLeaseDTO lease = authenticateLease(authorization, leaseId);
        AgentExecutionTaskDTO task = requireLeaseTaskActive(lease);
        String toStatus = StringUtils.upperCase(request.getStatus());
        if (!List.of(AgentExecutionStatus.RUNNING, AgentExecutionStatus.WAITING_LOGIN,
                AgentExecutionStatus.WAITING_HUMAN,
                AgentExecutionStatus.WRITING_BACK, AgentExecutionStatus.FAILED).contains(toStatus)) {
            throw new MSException("UNSUPPORTED_CONTRACT_VALUE: runner task status");
        }
        AgentExecutionStateMachine.requireTransition(task.getStatus(), toStatus);
        int updated = executionMapper.transitionTaskStatus(task.getId(), task.getStatus(),
                task.getVersion() == null ? 0 : task.getVersion(), toStatus,
                "runner:" + lease.getRunnerId(), System.currentTimeMillis());
        if (updated != 1) {
            throw new MSException("RUNNER_TASK_STATE_CONFLICT");
        }
        if (AgentExecutionStatus.WAITING_LOGIN.equals(toStatus)) {
            humanRequestService.create(task.getId(), task.getProjectId(), "LOGIN", "需要人工登录",
                    sanitize(request.getReason()), "MEDIUM", "executor:" + lease.getRunnerId(),
                    task.getExecutedBy(), task.getTimeoutAt());
        } else if (AgentExecutionStatus.WAITING_HUMAN.equals(toStatus)) {
            humanRequestService.createForTaskRecipients(task.getId(), "LOGIN", "自动登录被 MFA 或验证码阻塞",
                    sanitize(request.getReason()), "MEDIUM", "executor:" + lease.getRunnerId(), true,
                    task.getTimeoutAt(), task.getTraceId());
            AgentCheckpointCreateRequest checkpoint = new AgentCheckpointCreateRequest();
            checkpoint.setExecutionId(lease.getExecutionId());
            checkpoint.setReason(StringUtils.defaultIfBlank(sanitize(request.getReason()), "LOGIN_BLOCKED"));
            checkpoint.setStateSnapshot(JSON.toJSONString(Map.of("phase", "LOGIN", "taskId", task.getId(),
                    "executionId", lease.getExecutionId(), "capturedAt", System.currentTimeMillis())));
            checkpoint.setRequestId("runner:"+lease.getExecutionId()+":login-blocked");
            checkpointService.create(task.getId(), lease.getId(), checkpoint);
        }
        execLogService.audit("AI_RUNNER_TASK_STATE", task.getId(),
                task.getStatus() + "->" + toStatus + ";" + sanitize(request.getReason()));
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void completeLease(String authorization, String leaseId, AgentRunnerLeaseCompleteRequest request) {
        AgentRunnerLeaseDTO lease = runnerLeaseAuthorizationService.authenticateLeaseForCompletion(authorization, leaseId);
        if("COMPLETED".equals(lease.getStatus())){
            if(!"COMPLETED".equalsIgnoreCase(request.getOutcome()))throw new MSException("RUNNER_LEASE_CONFLICT");
            return;
        }
        AgentExecutionTaskDTO task = executionMapper.selectTaskById(lease.getTaskId());
        if (task == null || !leaseId.equals(task.getRunnerLeaseId())) {
            throw new MSException("RUNNER_LEASE_TASK_MISMATCH");
        }
        String outcome = StringUtils.upperCase(StringUtils.trimToEmpty(request.getOutcome()));
        String leaseStatus;
        if ("COMPLETED".equals(outcome)) {
            if (AgentExecutionStatus.RUNNING.equals(task.getStatus())) {
                transitionRunnerTask(task, AgentExecutionStatus.WRITING_BACK, lease.getRunnerId());
                task.setStatus(AgentExecutionStatus.WRITING_BACK);
            } else if (!AgentExecutionStatus.WRITING_BACK.equals(task.getStatus())
                    && !(AgentExecutionStatus.TERMINAL.contains(task.getStatus()) && finalization.hasFrozen(task.getId(),lease.getExecutionId()))) {
                throw new MSException("RUNNER_TASK_NOT_READY_FOR_COMPLETION");
            }
            testDataLeaseService.releaseForExecution(lease.getExecutionId());
            if(AgentExecutionStatus.WRITING_BACK.equals(task.getStatus()))writebackService.writeback(task.getId());
            leaseStatus = "COMPLETED";
        } else if ("FAILED".equals(outcome)) {
            if (!AgentExecutionStatus.TERMINAL.contains(task.getStatus())) {
                transitionRunnerTask(task, AgentExecutionStatus.FAILED, lease.getRunnerId());
            }
            leaseStatus = "FAILED";
        } else if ("CANCELED".equals(outcome) && AgentExecutionStatus.CANCELED.equals(task.getStatus())) {
            leaseStatus = "CANCELED";
        } else {
            throw new MSException("UNSUPPORTED_CONTRACT_VALUE: lease.outcome");
        }
        int closed = executionMapper.closeRunnerLease(leaseId, lease.getRunnerId(), normalizedVersion(lease),
                leaseStatus, System.currentTimeMillis());
        if (closed != 1) {
            throw new MSException("RUNNER_LEASE_CONFLICT");
        }
        AgentExecutionTaskDTO completedTask = executionMapper.selectTaskById(task.getId());
        boolean verifiedSuccess = completedTask != null && "PASSED".equals(completedTask.getVerdict());
        String attemptStatus = "COMPLETED".equals(outcome) ? (verifiedSuccess ? "SUCCEEDED" : "NEEDS_REVIEW") : outcome;
        executionMapper.finishExecutionAttempt(lease.getExecutionId(), attemptStatus,
                "NEEDS_REVIEW".equals(attemptStatus) ? "QUALITY_GATE_NOT_PASSED" : "FAILED".equals(outcome) ? "EXECUTION_FAILED" : null,
                "NEEDS_REVIEW".equals(attemptStatus) ? "Platform checks or writeback did not pass" : "FAILED".equals(outcome) ? sanitize(request.getReason()) : null,
                System.currentTimeMillis());
        if (!"COMPLETED".equals(outcome)) {
            testDataLeaseService.releaseForExecution(lease.getExecutionId());
        }
        execLogService.audit("AI_RUNNER_LEASE_CLOSED", task.getId(),
                "outcome=" + outcome + ";" + sanitize(request.getReason()));
    }

    @Scheduled(fixedDelayString = "${agent.execution.runner-heartbeat-ms:30000}")
    public void expireLeases() {
        long now = System.currentTimeMillis();
        for (AgentRunnerLeaseDTO lease : executionMapper.selectExpiredActiveLeases(now, 100)) {
            if (finalization.reconcileExpiredFinalization(lease)) {
                testDataLeaseService.releaseForExecution(lease.getExecutionId());
                continue;
            }
            int recovered = executionMapper.recoverExpiredTaskLease(lease.getTaskId(), lease.getId(), now);
            executionMapper.closeRunnerLease(lease.getId(), lease.getRunnerId(), normalizedVersion(lease), "EXPIRED", now);
            executionMapper.finishExecutionAttempt(lease.getExecutionId(), "EXPIRED", "LEASE_EXPIRED",
                    "Execution lease expired", now);
            testDataLeaseService.releaseForExecution(lease.getExecutionId());
            AgentExecutionTaskDTO recoveredTask = executionMapper.selectTaskById(lease.getTaskId());
            String outcome = recoveredTask == null ? "MISSING" : recoveredTask.getStatus();
            execLogService.audit("AI_RUNNER_LEASE_EXPIRED", lease.getTaskId(),
                    "leaseId=" + lease.getId() + ";recovered=" + recovered + ";outcome=" + outcome);
        }
    }

    public AgentRunnerLeaseDTO requireActiveLease(String authorization, String leaseId) {
        return runnerLeaseAuthorizationService.requireActiveLease(authorization, leaseId);
    }

    private AgentRunnerDTO authenticate(String authorization, String runnerId) {
        String token = bearerToken(authorization, "msrt_");
        AgentRunnerDTO runner = executionMapper.selectRunnerById(runnerId);
        if (runner == null || StringUtils.isBlank(runner.getAuthTokenHash()) || !MessageDigest.isEqual(
                hash(token).getBytes(StandardCharsets.UTF_8),
                runner.getAuthTokenHash().getBytes(StandardCharsets.UTF_8))) {
            throw new MSException("RUNNER_UNAUTHORIZED");
        }
        return runner;
    }

    private AgentRunnerLeaseDTO authenticateLease(String authorization, String leaseId) {
        return runnerLeaseAuthorizationService.authenticateLease(authorization, leaseId);
    }

    private AgentExecutionTaskDTO hydrate(AgentExecutionTaskDTO task) {
        List<AgentExecutionCaseDTO> cases = executionMapper.selectCasesByTaskId(task.getId());
        Map<String, List<AgentExecutionStepDTO>> stepsByCase = executionMapper.selectStepsByTaskId(task.getId()).stream()
                .collect(Collectors.groupingBy(AgentExecutionStepDTO::getExecutionCaseId,
                        LinkedHashMap::new, Collectors.toList()));
        cases.forEach(item -> item.setSteps(stepsByCase.getOrDefault(item.getId(), List.of())));
        task.setCases(cases);
        return task;
    }

    private void applyRuntimeEvent(AgentExecutionEventDTO event, Map<String, String> stepExecutionCaseIds) {
        long time = event.getEventTime();
        switch (event.getEventType()) {
            case "CASE_STARTED" -> executionMapper.markCaseStarted(event.getTaskId(), event.getCaseId(), time);
            case "STEP_STARTED" -> executionMapper.markStepStarted(event.getTaskId(), event.getStepId(),
                    event.getAttempt() == null ? 0 : event.getAttempt(), time);
            case "HEALING_STARTED" -> {
                executionMapper.markStepHealing(event.getTaskId(), event.getStepId(), time);
                persistHealingStarted(event, stepExecutionCaseIds.get(event.getStepId()));
            }
            case "HEALING_COMPLETED" -> {
                executionMapper.markStepHealingCompleted(event.getTaskId(), event.getStepId(), time);
                completeHealing(event, "SUCCESS");
            }
            case "ASSERTION_FAILED" -> {
                executionMapper.markStepCompleted(event.getTaskId(), event.getStepId(),
                        AgentExecutionStatus.FAILED, null, event.getMessage(), failureCategory(event), false, time);
                completeHealing(event, "FAILED");
            }
            case "STEP_COMPLETED" -> {
                boolean needsReview = "ERROR".equals(event.getLevel()) || StringUtils.contains(event.getMessage(), "人工");
                executionMapper.markStepCompleted(event.getTaskId(), event.getStepId(),
                        needsReview ? AgentExecutionStatus.CASE_NEEDS_REVIEW : AgentExecutionStatus.SUCCESS,
                        needsReview ? null : event.getMessage(), needsReview ? event.getMessage() : null,
                        needsReview ? "SCOPE_STEP_AMBIGUOUS" : null, false, time);
            }
            case "CASE_COMPLETED" -> {
                boolean failed = !"INFO".equals(event.getLevel());
                executionMapper.markCaseCompleted(event.getTaskId(), event.getCaseId(),
                        failed ? AgentExecutionStatus.FAILED : AgentExecutionStatus.SUCCESS,
                        failed ? "ERROR" : "SUCCESS", failed ? event.getMessage() : null, time);
            }
            default -> {
                // Other event types are facts retained for audit and do not directly mutate runtime rows.
            }
        }
    }

    private void persistHealingStarted(AgentExecutionEventDTO event, String executionCaseId) {
        if (StringUtils.isBlank(executionCaseId)) {
            throw new MSException("RUNNER_EVENT_STEP_MISMATCH");
        }
        Map<?, ?> metadata;
        try {
            metadata = JSON.parseMap(StringUtils.defaultString(event.getSanitizedMetadata(), "{}"));
        } catch (Exception ex) {
            throw new MSException("RUNNER_HEALING_METADATA_INVALID");
        }
        AgentExecutionHealingDTO healing = new AgentExecutionHealingDTO();
        healing.setId(IDGenerator.nextStr());
        healing.setTaskId(event.getTaskId());
        healing.setExecutionCaseId(executionCaseId);
        healing.setExecutionStepId(event.getStepId());
        healing.setAttempt(event.getAttempt() == null ? 0 : event.getAttempt());
        Object failureType = metadata.get("failureType");
        healing.setFailureType(StringUtils.abbreviate(
                failureType == null ? "LOCATOR_NOT_FOUND" : String.valueOf(failureType), 64));
        Object originalLocator = metadata.get("originalLocator");
        healing.setOriginalLocator(originalLocator == null ? null : JSON.toJSONString(originalLocator));
        Object selected = metadata.get("selectedLocator");
        String selectedLocator = selected == null ? null
                : StringUtils.abbreviate(StringUtils.trimToNull(String.valueOf(selected)), 2048);
        healing.setCandidateLocators(selectedLocator == null ? null : JSON.toJSONString(List.of(selectedLocator)));
        healing.setSelectedLocator(selectedLocator);
        healing.setReason(event.getMessage());
        healing.setConfidence(parseConfidence(metadata.get("confidence")));
        healing.setResult("STARTED");
        healing.setBeforeArtifactId(CollectionUtils.isEmpty(event.getArtifactIds()) ? null : event.getArtifactIds().getFirst());
        healing.setCreateTime(event.getEventTime());
        healing.setCreateUser(event.getCreateUser());
        executionMapper.insertHealing(healing);
    }

    private void completeHealing(AgentExecutionEventDTO event, String result) {
        executionMapper.completeHealing(event.getTaskId(), event.getStepId(),
                event.getAttempt() == null ? 0 : event.getAttempt(), result,
                CollectionUtils.isEmpty(event.getArtifactIds()) ? null : event.getArtifactIds().getFirst(),
                event.getEventTime());
    }

    private BigDecimal parseConfidence(Object value) {
        try {
            BigDecimal confidence = new BigDecimal(String.valueOf(value));
            return confidence.max(BigDecimal.ZERO).min(BigDecimal.ONE);
        } catch (Exception ex) {
            return BigDecimal.ZERO;
        }
    }

    private String failureCategory(AgentExecutionEventDTO event) {
        try {
            Object value = JSON.parseMap(StringUtils.defaultString(event.getSanitizedMetadata())).get("failureCategory");
            return StringUtils.abbreviate(StringUtils.defaultIfBlank(String.valueOf(value), "ASSERTION_MISMATCH"), 64);
        } catch (Exception ignored) {
            return "ASSERTION_MISMATCH";
        }
    }

    private void validateEventScope(String eventType, String caseId, String stepId, Set<String> taskCaseIds,
                                    Map<String, String> stepCaseIds) {
        boolean caseEvent = Set.of("CASE_STARTED", "CASE_COMPLETED").contains(eventType);
        boolean stepEvent = Set.of("STEP_STARTED", "ACTION_COMPLETED", "ASSERTION_FAILED", "HEALING_STARTED",
                "HEALING_COMPLETED", "STEP_COMPLETED").contains(eventType);
        if ((caseEvent || stepEvent) && !taskCaseIds.contains(caseId)) {
            throw new MSException("RUNNER_EVENT_CASE_MISMATCH");
        }
        if (stepEvent && (!stepCaseIds.containsKey(stepId) || !StringUtils.equals(caseId, stepCaseIds.get(stepId)))) {
            throw new MSException("RUNNER_EVENT_STEP_MISMATCH");
        }
    }

    private void transitionRunnerTask(AgentExecutionTaskDTO task, String toStatus, String runnerId) {
        AgentExecutionStateMachine.requireTransition(task.getStatus(), toStatus);
        int updated = executionMapper.transitionTaskStatus(task.getId(), task.getStatus(),
                task.getVersion() == null ? 0 : task.getVersion(), toStatus,
                "runner:" + runnerId, System.currentTimeMillis());
        if (updated != 1) {
            throw new MSException("RUNNER_TASK_STATE_CONFLICT");
        }
    }

    private List<String> validateArtifacts(String taskId, List<String> artifactIds) {
        if (artifactIds == null || artifactIds.isEmpty()) {
            return List.of();
        }
        if (artifactIds.size() > 20) {
            throw new MSException("RUNNER_EVENT_ARTIFACT_LIMIT");
        }
        return artifactIds.stream().distinct().peek(id -> {
            AgentExecutionArtifactDTO artifact = executionMapper.selectArtifactById(id);
            if (artifact == null || !taskId.equals(artifact.getTaskId()) || !"AVAILABLE".equals(artifact.getStatus())) {
                throw new MSException("RUNNER_EVENT_ARTIFACT_MISMATCH");
            }
        }).toList();
    }

    private int normalizedVersion(AgentRunnerLeaseDTO lease) {
        return lease.getVersion() == null ? 0 : lease.getVersion();
    }

    private AgentExecutionTaskDTO requireLeaseTaskActive(AgentRunnerLeaseDTO lease) {
        return runnerLeaseAuthorizationService.requireLeaseTaskActive(lease);
    }

    private String bearerToken(String authorization, String prefix) {
        if (StringUtils.isBlank(authorization) || !authorization.startsWith("Bearer ")) {
            throw new MSException("RUNNER_UNAUTHORIZED");
        }
        String token = authorization.substring("Bearer ".length()).trim();
        if (!token.startsWith(prefix)) {
            throw new MSException("RUNNER_UNAUTHORIZED");
        }
        return token;
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String normalizeEventLevel(String level) {
        String normalized = StringUtils.upperCase(StringUtils.defaultIfBlank(level, "INFO"));
        return Set.of("DEBUG", "INFO", "WARN", "ERROR").contains(normalized) ? normalized : "INFO";
    }

    private String sanitize(String value) {
        return AgentSensitiveDataSanitizer.sanitize(value);
    }

    private void assertFrozenContract(AgentExecutionTaskDTO task) {
        if (StringUtils.isAnyBlank(task.getExecutionContract(), task.getExecutionContractHash(), task.getContextSnapshotHash())) {
            throw new MSException("EXECUTION_CONTRACT_MISSING");
        }
        if (!MessageDigest.isEqual(hash(task.getExecutionContract()).getBytes(StandardCharsets.US_ASCII),
                task.getExecutionContractHash().getBytes(StandardCharsets.US_ASCII))) {
            throw new MSException("EXECUTION_CONTRACT_HASH_MISMATCH");
        }
        contractValidator.validateContract(JSON.parseObject(task.getExecutionContract(),
                new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>() { }));
    }

    private String hash(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new MSException("RUNNER_TOKEN_HASH_FAILED");
        }
    }

    private String requireUserId() {
        String userId = SessionUtils.getUserId();
        if (StringUtils.isBlank(userId)) {
            throw new MSException("无法解析当前用户");
        }
        return userId;
    }

    private List<String> resolveApprovedProjects(List<String> projectIdentities, String organizationId, String userId,
                                                 boolean required, String permission, String approvalError) {
        if (CollectionUtils.isEmpty(projectIdentities)) {
            if (required) {
                throw new MSException("RUNNER_PROJECT_SCOPE_REQUIRED");
            }
            return List.of();
        }
        LinkedHashSet<String> resolved = new LinkedHashSet<>();
        for (String identity : projectIdentities) {
            String projectId = projectService.resolveProjectId(identity);
            Project project = projectMapper.selectByPrimaryKey(projectId);
            if (project == null || Boolean.TRUE.equals(project.getDeleted()) || !Boolean.TRUE.equals(project.getEnable())
                    || !StringUtils.equals(organizationId, project.getOrganizationId())) {
                throw new MSException("RUNNER_PROJECT_SCOPE_INVALID");
            }
            if (!projectAccess.userHasPermission(userId, projectId, permission)) {
                throw new MSException(approvalError);
            }
            resolved.add(projectId);
        }
        return new ArrayList<>(resolved);
    }

    private String normalizeDeclaredValues(String raw, String errorCode) {
        if (StringUtils.isBlank(raw)) {
            return "[]";
        }
        List<String> values;
        try {
            values = JSON.parseArray(raw, String.class);
        } catch (Exception ignored) {
            values = Arrays.asList(raw.split(","));
        }
        if (values == null) {
            throw new MSException(errorCode);
        }
        List<String> normalized = values.stream()
                .map(StringUtils::trimToEmpty)
                .filter(StringUtils::isNotBlank)
                .map(StringUtils::upperCase)
                .distinct()
                .toList();
        if (normalized.size() > 128 || normalized.stream()
                .anyMatch(value -> !value.matches("[A-Z0-9][A-Z0-9._:-]{0,127}"))) {
            throw new MSException(errorCode);
        }
        return JSON.toJSONString(normalized);
    }

    private String normalizeNetworkZone(String networkZone) {
        String normalized = StringUtils.trimToNull(networkZone);
        if (normalized != null && (normalized.length() > 64
                || !normalized.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}"))) {
            throw new MSException("RUNNER_NETWORK_ZONE_INVALID");
        }
        return normalized;
    }
}
