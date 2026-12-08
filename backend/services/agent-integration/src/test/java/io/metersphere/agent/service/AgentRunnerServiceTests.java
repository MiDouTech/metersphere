package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentRunnerDTO;
import io.metersphere.agent.dto.AgentRunnerRegisterRequest;
import io.metersphere.agent.mapper.AgentExecutionMapper;
import io.metersphere.project.domain.Project;
import io.metersphere.project.mapper.ProjectMapper;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.uid.IDGenerator;
import io.metersphere.system.utils.SessionUtils;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentRunnerServiceTests {
    @Test
    void disabledFeaturePausesRunningWorkerButPreservesCancellation() {
        var mapper = mock(AgentExecutionMapper.class);
        var service = service(mapper, mock(AgentExecLogService.class));
        var authorization = mock(AgentRunnerLeaseAuthorizationService.class);
        ReflectionTestUtils.setField(service, "runnerLeaseAuthorizationService", authorization);
        var lease = new io.metersphere.agent.dto.AgentRunnerLeaseDTO();
        lease.setTaskId("task");
        Mockito.when(authorization.authenticateLease("auth", "lease")).thenReturn(lease);
        var task = new io.metersphere.agent.dto.AgentExecutionTaskDTO();
        task.setRunnerLeaseId("lease"); task.setStatus("RUNNING");
        Mockito.when(mapper.selectTaskById("task")).thenReturn(task);
        assertEquals("PAUSE", service.control("auth", "lease").getCommand());
        task.setStatus("PREPARING_BROWSER");
        assertEquals("PAUSE", service.control("auth", "lease").getCommand());
        task.setStatus("RUNNING");
        ReflectionTestUtils.setField(service, "llmEnabled", true);
        assertEquals("CONTINUE", service.control("auth", "lease").getCommand());
        ReflectionTestUtils.setField(service, "llmEnabled", false);
        task.setStatus("CANCELED");
        assertEquals("CANCEL", service.control("auth", "lease").getCommand());
    }
    @org.mockito.Mock private AgentExecutionClaimSafetyService claimSafety;

    @Test
    void registersDeclaredContainerIsolationMode() {
        AgentExecutionMapper mapper = mock(AgentExecutionMapper.class);
        AgentExecLogService logs = mock(AgentExecLogService.class);
        AgentRunnerService service = service(mapper, logs);
        AgentRunnerRegisterRequest request = request("container");

        try (MockedStatic<IDGenerator> ids = Mockito.mockStatic(IDGenerator.class);
             MockedStatic<SessionUtils> session = Mockito.mockStatic(SessionUtils.class)) {
            ids.when(IDGenerator::nextStr).thenReturn("runner-1");
            session.when(SessionUtils::getUserId).thenReturn("admin");
            session.when(SessionUtils::getCurrentOrganizationId).thenReturn("org-1");
            service.register(request);
        }

        ArgumentCaptor<AgentRunnerDTO> runner = ArgumentCaptor.forClass(AgentRunnerDTO.class);
        verify(mapper).insertRunner(runner.capture());
        assertEquals("CONTAINER", runner.getValue().getIsolationMode());
        assertEquals("BROWSER", runner.getValue().getRunnerType());
        verify(mapper).insertRunnerProjectScope("runner-1", "project-1", false, "admin",
                runner.getValue().getCreateTime());
    }

    @Test
    void rejectsUnknownIsolationMode() {
        AgentExecutionMapper mapper = mock(AgentExecutionMapper.class);
        AgentRunnerService service = service(mapper, mock(AgentExecLogService.class));
        try (MockedStatic<IDGenerator> ids = Mockito.mockStatic(IDGenerator.class);
             MockedStatic<SessionUtils> session = Mockito.mockStatic(SessionUtils.class)) {
            ids.when(IDGenerator::nextStr).thenReturn("runner-1");
            session.when(SessionUtils::getUserId).thenReturn("admin");
            session.when(SessionUtils::getCurrentOrganizationId).thenReturn("org-1");
            assertThrows(MSException.class, () -> service.register(request("host")));
        }
        verify(mapper, never()).insertRunner(Mockito.any());
    }

    @Test
    void rejectsCredentialApprovalOutsideRunnerProjects() {
        AgentExecutionMapper mapper = mock(AgentExecutionMapper.class);
        AgentRunnerService service = service(mapper, mock(AgentExecLogService.class));
        AgentRunnerRegisterRequest request = request("container");
        request.setCredentialProjectIds(List.of("project-2"));
        try (MockedStatic<SessionUtils> session = Mockito.mockStatic(SessionUtils.class)) {
            session.when(SessionUtils::getUserId).thenReturn("admin");
            session.when(SessionUtils::getCurrentOrganizationId).thenReturn("org-1");
            MSException error = assertThrows(MSException.class, () -> service.register(request));
            assertEquals("RUNNER_CREDENTIAL_PROJECT_SCOPE_INVALID", error.getMessage());
        }
        verify(mapper, never()).insertRunner(Mockito.any());
    }

    @Test
    void rejectsProjectScopeWithoutExecutionAdministrationApproval() {
        AgentExecutionMapper mapper = mock(AgentExecutionMapper.class);
        AgentRunnerService service = service(mapper, mock(AgentExecLogService.class));
        AgentBusinessAccess projectAccess = mock(AgentBusinessAccess.class);
        ReflectionTestUtils.setField(service, "projectAccess", projectAccess);
        try (MockedStatic<SessionUtils> session = Mockito.mockStatic(SessionUtils.class)) {
            session.when(SessionUtils::getUserId).thenReturn("runner-manager");
            session.when(SessionUtils::getCurrentOrganizationId).thenReturn("org-1");
            MSException error = assertThrows(MSException.class, () -> service.register(request("container")));
            assertEquals("RUNNER_PROJECT_APPROVAL_REQUIRED", error.getMessage());
        }
        verify(mapper, never()).insertRunner(Mockito.any());
    }

    @Test
    void recordsSeparatelyApprovedCredentialProject() {
        AgentExecutionMapper mapper = mock(AgentExecutionMapper.class);
        AgentRunnerService service = service(mapper, mock(AgentExecLogService.class));
        AgentRunnerRegisterRequest request = request("container");
        request.setCredentialProjectIds(List.of("project-1"));
        try (MockedStatic<IDGenerator> ids = Mockito.mockStatic(IDGenerator.class);
             MockedStatic<SessionUtils> session = Mockito.mockStatic(SessionUtils.class)) {
            ids.when(IDGenerator::nextStr).thenReturn("runner-1");
            session.when(SessionUtils::getUserId).thenReturn("admin");
            session.when(SessionUtils::getCurrentOrganizationId).thenReturn("org-1");
            service.register(request);
        }
        verify(mapper).insertRunnerProjectScope(Mockito.eq("runner-1"), Mockito.eq("project-1"),
                Mockito.eq(true), Mockito.eq("admin"), Mockito.anyLong());
    }

    private AgentRunnerService service(AgentExecutionMapper mapper, AgentExecLogService logs) {
        AgentRunnerService service = new AgentRunnerService();
        ReflectionTestUtils.setField(service, "executionMapper", mapper);
        ReflectionTestUtils.setField(service, "execLogService", logs);
        AgentProjectService projects = mock(AgentProjectService.class);
        when(projects.resolveProjectId(Mockito.anyString())).thenAnswer(invocation -> invocation.getArgument(0));
        Project project = new Project();
        project.setOrganizationId("org-1");
        project.setEnable(true);
        project.setDeleted(false);
        ProjectMapper projectMapper = mock(ProjectMapper.class);
        when(projectMapper.selectByPrimaryKey(Mockito.anyString())).thenReturn(project);
        AgentBusinessAccess projectAccess = mock(AgentBusinessAccess.class);
        when(projectAccess.userHasPermission(Mockito.anyString(), Mockito.anyString(), Mockito.anyString()))
                .thenReturn(true);
        ReflectionTestUtils.setField(service, "projectService", projects);
        ReflectionTestUtils.setField(service, "projectMapper", projectMapper);
        ReflectionTestUtils.setField(service, "projectAccess", projectAccess);
        return service;
    }

    private AgentRunnerRegisterRequest request(String isolationMode) {
        AgentRunnerRegisterRequest request = new AgentRunnerRegisterRequest();
        request.setName("runner");
        request.setRunnerVersion("1.0.0");
        request.setContractVersion("v1");
        request.setIsolationMode(isolationMode);
        request.setProjectIds(List.of("project-1"));
        return request;
    }
}
