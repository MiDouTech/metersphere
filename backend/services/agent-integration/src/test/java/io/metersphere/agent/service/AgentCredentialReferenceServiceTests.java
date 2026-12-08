package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentCredentialReferenceDTO;
import io.metersphere.agent.dto.AgentCredentialResolveRequest;
import io.metersphere.agent.dto.AgentRunnerLeaseDTO;
import io.metersphere.agent.mapper.AgentExecutionMapper;
import io.metersphere.sdk.exception.MSException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentCredentialReferenceServiceTests {
    @Test
    void doesNotDependOnRunnerWorkflowService() {
        Field[] fields = AgentCredentialReferenceService.class.getDeclaredFields();

        assertFalse(java.util.Arrays.stream(fields)
                .anyMatch(field -> field.getType().equals(AgentRunnerService.class)));
        assertTrue(java.util.Arrays.stream(fields)
                .anyMatch(field -> field.getType().equals(AgentRunnerLeaseAuthorizationService.class)));
    }

    @Test void expiredCredentialIsNeverReturnedAsUsable(){
        AgentCredentialReferenceService service=Mockito.spy(new AgentCredentialReferenceService());AgentCredentialReferenceDTO dto=new AgentCredentialReferenceDTO();dto.setId("c1");dto.setProjectId("p1");dto.setEnvironmentId("e1");dto.setBusinessRole("ADMIN");dto.setEnabled(true);dto.setStatus("ACTIVE");dto.setLastVerifyStatus("PASSED");dto.setExpiresAt(System.currentTimeMillis()-1);
        Mockito.doReturn(dto).when(service).getMetadata("c1");
        MSException error=Assertions.assertThrows(MSException.class,()->service.assertUsable("c1","p1","e1","ADMIN"));
        Assertions.assertEquals("CREDENTIAL_REFERENCE_EXPIRED",error.getMessage());
    }

    @Test
    void rejectsCredentialResolutionBeforeSecretLookupWhenRunnerIsOutOfScope() {
        AgentCredentialReferenceService service = new AgentCredentialReferenceService();
        AgentRunnerLeaseAuthorizationService leases = mock(AgentRunnerLeaseAuthorizationService.class);
        AgentExecutionMapper mapper = mock(AgentExecutionMapper.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AgentExecLogService audit = mock(AgentExecLogService.class);
        ReflectionTestUtils.setField(service, "runnerLeaseAuthorizationService", leases);
        ReflectionTestUtils.setField(service, "executionMapper", mapper);
        ReflectionTestUtils.setField(service, "jdbcTemplate", jdbc);
        ReflectionTestUtils.setField(service, "auditLog", audit);
        AgentRunnerLeaseDTO lease = new AgentRunnerLeaseDTO();
        lease.setTaskId("task-1");
        lease.setRunnerId("runner-1");
        lease.setExecutorChannel("MODEL_API_RUNNER");
        when(leases.requireActiveLease("Bearer lease", "lease-1")).thenReturn(lease);
        when(mapper.countRunnerCredentialEligibility("task-1", "runner-1")).thenReturn(0);
        AgentCredentialResolveRequest request = new AgentCredentialResolveRequest();
        request.setLeaseId("lease-1");

        MSException error = Assertions.assertThrows(MSException.class,
                () -> service.resolveForRunner("Bearer lease", "task-1", "credential-1", request));

        Assertions.assertEquals("RUNNER_CREDENTIAL_SCOPE_DENIED", error.getMessage());
        verifyNoInteractions(jdbc);
    }
}
