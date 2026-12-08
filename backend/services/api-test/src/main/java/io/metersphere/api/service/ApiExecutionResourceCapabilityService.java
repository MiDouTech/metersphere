package io.metersphere.api.service;

import io.metersphere.sdk.constants.ApiExecuteRunMode;
import io.metersphere.sdk.constants.ExecStatus;
import io.metersphere.sdk.dto.api.task.ApiRunModeConfigDTO;
import io.metersphere.sdk.dto.api.task.GetRunScriptRequest;
import io.metersphere.sdk.dto.api.task.TaskInfo;
import io.metersphere.sdk.dto.api.task.TaskItem;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import io.metersphere.sdk.util.LogUtils;
import io.metersphere.system.controller.handler.result.MsHttpResultCode;
import io.metersphere.system.domain.ExecTaskItem;
import io.metersphere.system.mapper.ExecTaskItemMapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

@Service
public class ApiExecutionResourceCapabilityService {
    private static final String CAPABILITY_PREFIX = "api:execute:resource:capability:";
    private static final String RETRY_PREFIX = "api:execute:resource:retry:";
    private static final long CAPABILITY_TTL_DAYS = 1L;
    private static final long RETRY_TTL_MINUTES = 5L;
    private static final int TOKEN_BYTES = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private ExecTaskItemMapper execTaskItemMapper;

    public void issue(TaskInfo taskInfo, TaskItem taskItem, String runnerId) {
        revoke(taskItem);

        byte[] tokenBytes = new byte[TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(tokenBytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        ExecutionResourceCapability capability = ExecutionResourceCapability.from(taskInfo, taskItem, runnerId);
        stringRedisTemplate.opsForValue().set(
                getCapabilityKey(token), JSON.toJSONString(capability), CAPABILITY_TTL_DAYS, TimeUnit.DAYS);
        taskItem.setExecutionResourceToken(token);
    }

    public void revoke(TaskItem taskItem) {
        if (taskItem == null || StringUtils.isBlank(taskItem.getExecutionResourceToken())) {
            return;
        }
        String token = taskItem.getExecutionResourceToken();
        stringRedisTemplate.delete(getCapabilityKey(token));
        stringRedisTemplate.delete(getRetryKey(token));
        taskItem.setExecutionResourceToken(null);
    }

    public GetRunScriptRequest authorize(GetRunScriptRequest untrustedRequest) {
        String token = getPresentedToken(untrustedRequest);
        if (StringUtils.isBlank(token)) {
            throw unauthorized("MISSING_CAPABILITY");
        }

        String capabilityKey = getCapabilityKey(token);
        String serializedCapability = stringRedisTemplate.opsForValue().getAndDelete(capabilityKey);
        boolean retry = false;
        if (StringUtils.isBlank(serializedCapability)) {
            serializedCapability = stringRedisTemplate.opsForValue().get(getRetryKey(token));
            retry = true;
        }
        if (StringUtils.isBlank(serializedCapability)) {
            throw unauthorized("UNKNOWN_OR_EXPIRED_CAPABILITY");
        }

        ExecutionResourceCapability capability;
        try {
            capability = JSON.parseObject(serializedCapability, ExecutionResourceCapability.class);
        } catch (RuntimeException exception) {
            throw unauthorized("INVALID_CAPABILITY_STATE");
        }

        if (capability == null || !capability.matches(untrustedRequest)) {
            throw unauthorized("CAPABILITY_BINDING_MISMATCH");
        }
        if (retry && (StringUtils.isBlank(capability.getThreadId())
                || !Objects.equals(capability.getThreadId(), untrustedRequest.getThreadId()))) {
            throw unauthorized("RETRY_RUNNER_MISMATCH");
        }
        validatePersistedTask(capability);
        if (!retry && StringUtils.isNotBlank(untrustedRequest.getThreadId())) {
            capability.setThreadId(untrustedRequest.getThreadId());
            stringRedisTemplate.opsForValue().set(
                    getRetryKey(token), JSON.toJSONString(capability), RETRY_TTL_MINUTES, TimeUnit.MINUTES);
        }
        return capability.toTrustedRequest(untrustedRequest.getThreadId());
    }

    private void validatePersistedTask(ExecutionResourceCapability capability) {
        if (ApiExecuteRunMode.isDebug(capability.getRunMode())) {
            return;
        }

        ExecTaskItem taskItem = execTaskItemMapper.selectByPrimaryKey(capability.getTaskItemId());
        boolean activeTask = taskItem != null
                && !BooleanUtils.isTrue(taskItem.getDeleted())
                && StringUtils.equalsAny(taskItem.getStatus(),
                ExecStatus.PENDING.name(), ExecStatus.RUNNING.name(), ExecStatus.RERUNNING.name());
        boolean exactBinding = activeTask
                && Objects.equals(taskItem.getTaskId(), capability.getTaskId())
                && Objects.equals(taskItem.getResourceId(), capability.getResourceId())
                && Objects.equals(taskItem.getResourceType(), capability.getResourceType())
                && Objects.equals(taskItem.getProjectId(), capability.getProjectId())
                && Objects.equals(taskItem.getExecutor(), capability.getUserId());
        if (!exactBinding) {
            throw unauthorized("TASK_STATE_MISMATCH");
        }
    }

    private String getPresentedToken(GetRunScriptRequest request) {
        if (request == null || request.getTaskItem() == null) {
            return null;
        }
        return request.getTaskItem().getExecutionResourceToken();
    }

    private String getCapabilityKey(String token) {
        return CAPABILITY_PREFIX + DigestUtils.sha256Hex(token);
    }

    private String getRetryKey(String token) {
        return RETRY_PREFIX + DigestUtils.sha256Hex(token);
    }

    private MSException unauthorized(String category) {
        LogUtils.warn("execution_resource_access_denied stage=CAPABILITY_VALIDATION category={}", category);
        return new MSException(MsHttpResultCode.UNAUTHORIZED);
    }

    @Data
    public static class ExecutionResourceCapability {
        private String taskItemId;
        private String taskId;
        private String resourceId;
        private String resourceType;
        private String projectId;
        private String reportId;
        private String userId;
        private String runMode;
        private ApiRunModeConfigDTO runModeConfig;
        private Boolean needParseScript;
        private Boolean batch;
        private String poolId;
        private String triggerMode;
        private Boolean rerun;
        private Long requestCount;
        private String runnerId;
        private String threadId;

        static ExecutionResourceCapability from(TaskInfo taskInfo, TaskItem taskItem, String runnerId) {
            ExecutionResourceCapability capability = new ExecutionResourceCapability();
            capability.setTaskItemId(taskItem.getId());
            capability.setTaskId(taskInfo.getTaskId());
            capability.setResourceId(taskItem.getResourceId());
            capability.setResourceType(taskInfo.getResourceType());
            capability.setProjectId(taskInfo.getProjectId());
            capability.setReportId(taskItem.getReportId());
            capability.setUserId(taskInfo.getUserId());
            capability.setRunMode(taskInfo.getRunMode());
            capability.setRunModeConfig(taskInfo.getRunModeConfig());
            capability.setNeedParseScript(taskInfo.getNeedParseScript());
            capability.setBatch(taskInfo.getBatch());
            capability.setPoolId(taskInfo.getPoolId());
            capability.setTriggerMode(taskInfo.getTriggerMode());
            capability.setRerun(taskInfo.getRerun());
            capability.setRequestCount(taskItem.getRequestCount());
            capability.setRunnerId(runnerId);
            return capability;
        }

        boolean matches(GetRunScriptRequest request) {
            TaskItem taskItem = request.getTaskItem();
            return taskItem != null
                    && Objects.equals(taskItemId, taskItem.getId())
                    && Objects.equals(resourceId, taskItem.getResourceId())
                    && Objects.equals(reportId, taskItem.getReportId())
                    && Objects.equals(taskId, request.getTaskId())
                    && Objects.equals(resourceType, request.getResourceType())
                    && Objects.equals(userId, request.getUserId())
                    && Objects.equals(runMode, request.getRunMode())
                    && Objects.equals(runModeConfig, request.getRunModeConfig())
                    && Objects.equals(needParseScript, request.getNeedParseScript())
                    && Objects.equals(batch, request.getBatch())
                    && Objects.equals(poolId, request.getPoolId())
                    && Objects.equals(triggerMode, request.getTriggerMode())
                    && Objects.equals(rerun, request.getRerun());
        }

        GetRunScriptRequest toTrustedRequest(String threadId) {
            TaskItem trustedTaskItem = new TaskItem();
            trustedTaskItem.setId(taskItemId);
            trustedTaskItem.setResourceId(resourceId);
            trustedTaskItem.setReportId(reportId);
            trustedTaskItem.setRequestCount(requestCount);

            GetRunScriptRequest trustedRequest = new GetRunScriptRequest();
            trustedRequest.setTaskItem(trustedTaskItem);
            trustedRequest.setUserId(userId);
            trustedRequest.setRunMode(runMode);
            trustedRequest.setRunModeConfig(runModeConfig);
            trustedRequest.setResourceType(resourceType);
            trustedRequest.setNeedParseScript(needParseScript);
            trustedRequest.setThreadId(threadId);
            trustedRequest.setBatch(batch);
            trustedRequest.setTaskId(taskId);
            trustedRequest.setPoolId(poolId);
            trustedRequest.setTriggerMode(triggerMode);
            trustedRequest.setRerun(rerun);
            return trustedRequest;
        }
    }
}
