package io.metersphere.api.service.definition;

import io.metersphere.api.domain.ApiDocShare;
import io.metersphere.api.dto.definition.request.ApiDocShareExportRequest;
import io.metersphere.api.mapper.ApiDocShareMapper;
import io.metersphere.api.mapper.ExtApiDefinitionMapper;
import io.metersphere.api.service.ApiTestService;
import io.metersphere.project.domain.Project;
import io.metersphere.project.mapper.ProjectMapper;
import io.metersphere.sdk.exception.MSException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ApiDocShareServiceTest {

	@Mock
	private ExtApiDefinitionMapper extApiDefinitionMapper;
	@Mock
	private ApiDocShareMapper apiDocShareMapper;
	@Mock
	private ApiDefinitionExportService apiDefinitionExportService;
	@Mock
	private StringRedisTemplate redis;
	@Mock
	private ValueOperations<String, String> values;
	@Mock
	private ApiTestService apiTestService;
	@Mock
	private ProjectMapper projectMapper;
	@InjectMocks
	private ApiDocShareService apiDocShareService;

	@BeforeEach
	void setUp() {
		MockitoAnnotations.openMocks(this);
		when(redis.opsForValue()).thenReturn(values);
		when(values.get(anyString())).thenReturn("share-1:0");
		when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
		Project project = new Project();
		project.setOrganizationId("org-1");
		when(projectMapper.selectByPrimaryKey("project-1")).thenReturn(project);
		when(apiTestService.getProtocols("org-1")).thenReturn(List.of());
	}

	@Test
	void bindsPathFilterAsData() {
		String maliciousPath = "' OR 1=1 -- ";
		ApiDocShare docShare = buildShare("PATH", "project-1");
		docShare.setRangeMatchSymbol("EQUALS");
		docShare.setRangeMatchVal(maliciousPath);
		when(extApiDefinitionMapper.getIdsByShareParam("project-1", "PATH", "EQUALS", maliciousPath, List.of()))
			.thenReturn(List.of("api-1"));

		assertEquals(List.of("api-1"), apiDocShareService.getShareIdsByParam(docShare));
		verify(extApiDefinitionMapper).getIdsByShareParam("project-1", "PATH", "EQUALS", maliciousPath, List.of());
	}

	@Test
	void preservesModuleFilterValues() {
		ApiDocShare docShare = buildShare("MODULE", "project-1");
		docShare.setRangeMatchVal("module-1,module-2");
		when(extApiDefinitionMapper.getIdsByShareParam("project-1", "MODULE", null,
			"module-1,module-2", List.of("module-1", "module-2"))).thenReturn(List.of("api-1", "api-2"));

		assertEquals(List.of("api-1", "api-2"), apiDocShareService.getShareIdsByParam(docShare));
	}

	@Test
	void exportsAllowedIdsFromStoredProject() {
		ApiDocShare docShare = buildShare("ALL", "project-1");
		ApiDocShareExportRequest request = buildExportRequest("api-1");
		request.setProjectId("untrusted-project");
		when(apiDocShareMapper.selectByPrimaryKey("share-1")).thenReturn(docShare);
		when(extApiDefinitionMapper.getIdsByShareParam("project-1", "ALL", null, null, List.of()))
			.thenReturn(List.of("api-1"));
		when(apiDefinitionExportService.exportApiDefinition(request, "swagger", "user-1")).thenReturn("task-1");

		assertEquals("task-1", apiDocShareService.export(request, "swagger", "capability-1"));
		assertEquals("project-1", request.getProjectId());
		verify(apiDefinitionExportService).exportApiDefinition(request, "swagger", "user-1");
	}

	@Test
	void rejectsIdsOutsideShareScope() {
		ApiDocShare docShare = buildShare("ALL", "project-1");
		ApiDocShareExportRequest request = buildExportRequest("foreign-api");
		when(apiDocShareMapper.selectByPrimaryKey("share-1")).thenReturn(docShare);
		when(extApiDefinitionMapper.getIdsByShareParam("project-1", "ALL", null, null, List.of()))
			.thenReturn(List.of("api-1"));

		try (var translator = org.mockito.Mockito.mockStatic(io.metersphere.sdk.util.Translator.class)) {
			translator.when(() -> io.metersphere.sdk.util.Translator.get("no_permission_to_resource")).thenReturn("denied");
			assertThrows(MSException.class, () -> apiDocShareService.export(request, "swagger", "capability-1"));
		}
		verifyNoInteractions(apiDefinitionExportService);
	}

	private ApiDocShare buildShare(String apiRange, String projectId) {
		ApiDocShare docShare = new ApiDocShare();
		docShare.setId("share-1");
		docShare.setAllowExport(true);
		docShare.setCreateUser("user-1");
		docShare.setApiRange(apiRange);
		docShare.setProjectId(projectId);
		return docShare;
	}

	private ApiDocShareExportRequest buildExportRequest(String apiId) {
		ApiDocShareExportRequest request = new ApiDocShareExportRequest();
		request.setShareId("share-1");
		request.setFileId("file-1");
		request.setSelectIds(List.of(apiId));
		return request;
	}
}
