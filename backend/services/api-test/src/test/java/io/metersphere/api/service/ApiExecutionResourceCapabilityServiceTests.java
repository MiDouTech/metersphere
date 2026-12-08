package io.metersphere.api.service;

import io.metersphere.sdk.constants.ApiExecuteResourceType;
import io.metersphere.sdk.constants.ApiExecuteRunMode;
import io.metersphere.sdk.constants.ExecStatus;
import io.metersphere.sdk.dto.api.task.GetRunScriptRequest;
import io.metersphere.sdk.dto.api.task.TaskInfo;
import io.metersphere.sdk.dto.api.task.TaskItem;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.FilterChainUtils;
import io.metersphere.system.domain.ExecTaskItem;
import io.metersphere.system.mapper.ExecTaskItemMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ApiExecutionResourceCapabilityServiceTests {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final ExecTaskItemMapper taskItemMapper = mock(ExecTaskItemMapper.class);
    private final ApiExecutionResourceCapabilityService service = new ApiExecutionResourceCapabilityService();

    @BeforeEach
    void setUp() {
        when(redis.opsForValue()).thenReturn(values);
        ReflectionTestUtils.setField(service, "stringRedisTemplate", redis);
        ReflectionTestUtils.setField(service, "execTaskItemMapper", taskItemMapper);
    }

    @Test
    void missingCapabilityRejectsCallerSelectedCase() {
        GetRunScriptRequest request = request(taskInfo(), taskItem());
        request.getTaskItem().setResourceId("victim-case");

        assertThrows(MSException.class, () -> service.authorize(request));
        verify(values, never()).getAndDelete(anyString());
        verifyNoInteractions(taskItemMapper);
    }

    @Test
    void anonymousFilterNoLongerExposesResourceWildcard() {
        var filterChain = FilterChainUtils.loadBaseFilterChain();

        assertFalse(filterChain.containsKey("/api/execute/resource/**"));
        assertEquals("anon", filterChain.get("/api/execute/resource/script"));
        assertEquals("anon", filterChain.get("/api/execute/resource/file"));
    }

    @Test
    void primaryCapabilityIsRandomHashedAndConsumedOnce() {
        TaskInfo taskInfo = taskInfo();
        TaskItem taskItem = taskItem();
        service.issue(taskInfo, taskItem, "runner-a");

        assertNotNull(taskItem.getExecutionResourceToken());
        assertEquals(43, taskItem.getExecutionResourceToken().length());
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> manifest = ArgumentCaptor.forClass(String.class);
        verify(values).set(key.capture(), manifest.capture(), eq(1L), eq(TimeUnit.DAYS));
        assertFalse(key.getValue().contains(taskItem.getExecutionResourceToken()));

        when(values.getAndDelete(key.getValue()))
                .thenReturn(manifest.getValue())
                .thenReturn((String) null);
        when(taskItemMapper.selectByPrimaryKey("item-a")).thenReturn(persistedTaskItem());
        GetRunScriptRequest request = request(taskInfo, taskItem);
        request.setThreadId("runner-thread-a");

        GetRunScriptRequest trusted = service.authorize(request);
        assertEquals("case-a", trusted.getTaskItem().getResourceId());
        assertEquals("runner-thread-a", trusted.getThreadId());
        assertNull(trusted.getTaskItem().getExecutionResourceToken());
        assertThrows(MSException.class, () -> service.authorize(request));
    }

    @Test
    void sameRunnerThreadRetainsBoundRetryBehavior() {
        TaskInfo taskInfo = taskInfo();
        TaskItem taskItem = taskItem();
        service.issue(taskInfo, taskItem, "runner-a");
        ArgumentCaptor<String> primaryManifest = ArgumentCaptor.forClass(String.class);
        verify(values).set(anyString(), primaryManifest.capture(), eq(1L), eq(TimeUnit.DAYS));
        when(values.getAndDelete(anyString()))
                .thenReturn(primaryManifest.getValue())
                .thenReturn((String) null)
                .thenReturn((String) null);
        when(taskItemMapper.selectByPrimaryKey("item-a")).thenReturn(persistedTaskItem());
        GetRunScriptRequest request = request(taskInfo, taskItem);
        request.setThreadId("runner-thread-a");

        service.authorize(request);
        ArgumentCaptor<String> retryManifest = ArgumentCaptor.forClass(String.class);
        verify(values).set(anyString(), retryManifest.capture(), eq(5L), eq(TimeUnit.MINUTES));
        when(values.get(anyString())).thenReturn(retryManifest.getValue());

        assertEquals("case-a", service.authorize(request).getTaskItem().getResourceId());
        request.setThreadId("different-runner-thread");
        assertThrows(MSException.class, () -> service.authorize(request));
    }

    @Test
    void alteredTaskBindingIsRejectedBeforeCaseLookup() {
        TaskInfo taskInfo = taskInfo();
        TaskItem taskItem = taskItem();
        service.issue(taskInfo, taskItem, "runner-a");
        ArgumentCaptor<String> manifest = ArgumentCaptor.forClass(String.class);
        verify(values).set(anyString(), manifest.capture(), eq(1L), eq(TimeUnit.DAYS));
        when(values.getAndDelete(anyString())).thenReturn(manifest.getValue());

        GetRunScriptRequest request = request(taskInfo, taskItem);
        request.getTaskItem().setResourceId("victim-case");

        assertThrows(MSException.class, () -> service.authorize(request));
        verifyNoInteractions(taskItemMapper);
    }

    @Test
    void crossProjectPersistedTaskIsRejected() {
        TaskInfo taskInfo = taskInfo();
        TaskItem taskItem = taskItem();
        service.issue(taskInfo, taskItem, "runner-a");
        ArgumentCaptor<String> manifest = ArgumentCaptor.forClass(String.class);
        verify(values).set(anyString(), manifest.capture(), eq(1L), eq(TimeUnit.DAYS));
        when(values.getAndDelete(anyString())).thenReturn(manifest.getValue());
        ExecTaskItem persistedTaskItem = persistedTaskItem();
        persistedTaskItem.setProjectId("different-project");
        when(taskItemMapper.selectByPrimaryKey("item-a")).thenReturn(persistedTaskItem);

        assertThrows(MSException.class, () -> service.authorize(request(taskInfo, taskItem)));
    }

    @Test
    void validDebugCapabilityPreservesLocalRunnerFlow() {
        TaskInfo taskInfo = taskInfo();
        taskInfo.setRunMode(ApiExecuteRunMode.FRONTEND_DEBUG.name());
        taskInfo.setTaskId("debug-task");
        TaskItem taskItem = taskItem();
        taskItem.setId("debug-item");
        service.issue(taskInfo, taskItem, "FRONTEND_LOCAL");
        ArgumentCaptor<String> manifest = ArgumentCaptor.forClass(String.class);
        verify(values).set(anyString(), manifest.capture(), eq(1L), eq(TimeUnit.DAYS));
        when(values.getAndDelete(anyString())).thenReturn(manifest.getValue());

        GetRunScriptRequest trusted = service.authorize(request(taskInfo, taskItem));

        assertEquals(ApiExecuteRunMode.FRONTEND_DEBUG.name(), trusted.getRunMode());
        assertEquals("debug-item", trusted.getTaskItem().getId());
        verifyNoInteractions(taskItemMapper);
    }

    private TaskInfo taskInfo() {
        TaskInfo taskInfo = new TaskInfo();
        taskInfo.setTaskId("task-a");
        taskInfo.setProjectId("project-a");
        taskInfo.setUserId("user-a");
        taskInfo.setRunMode(ApiExecuteRunMode.RUN.name());
        taskInfo.setResourceType(ApiExecuteResourceType.API_CASE.name());
        taskInfo.setNeedParseScript(true);
        taskInfo.setBatch(false);
        taskInfo.setPoolId("pool-a");
        return taskInfo;
    }

    private TaskItem taskItem() {
        TaskItem taskItem = new TaskItem();
        taskItem.setId("item-a");
        taskItem.setResourceId("case-a");
        taskItem.setReportId("report-a");
        taskItem.setRequestCount(1L);
        return taskItem;
    }

    private GetRunScriptRequest request(TaskInfo taskInfo, TaskItem taskItem) {
        GetRunScriptRequest request = new GetRunScriptRequest();
        request.setTaskItem(taskItem);
        request.setUserId(taskInfo.getUserId());
        request.setRunMode(taskInfo.getRunMode());
        request.setRunModeConfig(taskInfo.getRunModeConfig());
        request.setResourceType(taskInfo.getResourceType());
        request.setNeedParseScript(taskInfo.getNeedParseScript());
        request.setBatch(taskInfo.getBatch());
        request.setTaskId(taskInfo.getTaskId());
        request.setPoolId(taskInfo.getPoolId());
        request.setTriggerMode(taskInfo.getTriggerMode());
        request.setRerun(taskInfo.getRerun());
        return request;
    }

    private ExecTaskItem persistedTaskItem() {
        ExecTaskItem taskItem = new ExecTaskItem();
        taskItem.setId("item-a");
        taskItem.setTaskId("task-a");
        taskItem.setResourceId("case-a");
        taskItem.setResourceType(ApiExecuteResourceType.API_CASE.name());
        taskItem.setProjectId("project-a");
        taskItem.setExecutor("user-a");
        taskItem.setStatus(ExecStatus.PENDING.name());
        taskItem.setDeleted(false);
        return taskItem;
    }
}
