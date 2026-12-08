package io.metersphere.api.service.definition;

import io.metersphere.api.domain.ApiDocShare;
import io.metersphere.api.dto.definition.ApiDefinitionDTO;
import io.metersphere.api.dto.definition.ApiDocShareDetail;
import io.metersphere.api.dto.definition.request.ApiDocShareCheckRequest;
import io.metersphere.api.dto.definition.request.ApiDocShareExportRequest;
import io.metersphere.api.dto.definition.request.ApiDocShareModuleRequest;
import io.metersphere.api.mapper.ApiDocShareMapper;
import io.metersphere.api.mapper.ExtApiDefinitionMapper;
import io.metersphere.api.service.ApiTestService;
import io.metersphere.project.domain.Project;
import io.metersphere.project.mapper.ProjectMapper;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.Translator;
import io.metersphere.system.dto.ProtocolDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ApiDocShareServiceTests {

	private final ApiDocShareService service = new ApiDocShareService();
	private final ApiDocShareMapper shareMapper = mock(ApiDocShareMapper.class);
	private final ExtApiDefinitionMapper definitionMapper = mock(ExtApiDefinitionMapper.class);
	private final ApiDefinitionService definitionService = mock(ApiDefinitionService.class);
	private final ApiDefinitionExportService exportService = mock(ApiDefinitionExportService.class);
	private final ApiTestService apiTestService = mock(ApiTestService.class);
	private final ProjectMapper projectMapper = mock(ProjectMapper.class);
	private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
	private final ValueOperations<String, String> valueOperations = mock(ValueOperations.class);

	@BeforeEach
	void setUp() {
		ReflectionTestUtils.setField(service, "apiDocShareMapper", shareMapper);
		ReflectionTestUtils.setField(service, "extApiDefinitionMapper", definitionMapper);
		ReflectionTestUtils.setField(service, "apiDefinitionService", definitionService);
		ReflectionTestUtils.setField(service, "apiDefinitionExportService", exportService);
		ReflectionTestUtils.setField(service, "apiTestService", apiTestService);
		ReflectionTestUtils.setField(service, "projectMapper", projectMapper);
		ReflectionTestUtils.setField(service, "stringRedisTemplate", redisTemplate);
		when(redisTemplate.opsForValue()).thenReturn(valueOperations);
		when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
	}

	@Test
	void definitionReadRequiresServerIssuedCapability() {
		try (var translator = mockStatic(Translator.class)) {
			translator.when(() -> Translator.get("no_permission_to_resource")).thenReturn("denied");

			assertThrows(MSException.class, () -> service.getDefinition("definition-a", ""));

			verifyNoInteractions(shareMapper, definitionMapper, definitionService);
		}
	}

	@Test
	void validCapabilityAllowsOnlySharedDefinition() {
		ApiDocShare share = share("share-a", true);
		ApiDefinitionDTO expected = new ApiDefinitionDTO();
		when(valueOperations.get(anyString())).thenReturn("share-a:7");
		when(shareMapper.selectByPrimaryKey("share-a")).thenReturn(share);
		when(definitionMapper.getIdsByShareParam("project-a", "ALL", null, null, List.of())).thenReturn(List.of("definition-a"));
		when(definitionService.get("definition-a", "creator-a")).thenReturn(expected);

		assertSame(expected, service.getDefinition("definition-a", "secret-capability"));
		verify(definitionService).get("definition-a", "creator-a");
		verify(valueOperations).get(argThat((String key) -> key.startsWith("api:doc:share:access:")
				&& !key.contains("secret-capability")));

		try (var translator = mockStatic(Translator.class)) {
			translator.when(() -> Translator.get("no_permission_to_resource")).thenReturn("denied");
			assertThrows(MSException.class, () -> service.getDefinition("definition-b", "secret-capability"));
		}
		verify(definitionService, never()).get(eq("definition-b"), anyString());
	}

	@Test
	void expiredCapabilityCannotReachDefinitionLookup() {
		ApiDocShare share = share("share-a", true);
		share.setInvalidTime(System.currentTimeMillis() - 1);
		when(valueOperations.get(anyString())).thenReturn("share-a:7");
		when(shareMapper.selectByPrimaryKey("share-a")).thenReturn(share);

		try (var translator = mockStatic(Translator.class)) {
			translator.when(() -> Translator.get("connection_expired")).thenReturn("expired");
			assertThrows(MSException.class, () -> service.getDefinition("definition-a", "secret-capability"));
		}
		verifyNoInteractions(definitionMapper, definitionService);
	}

	@Test
	void capabilityCannotAuthorizeAnotherShare() {
		ApiDocShare share = share("share-a", true);
		when(valueOperations.get(anyString())).thenReturn("share-a:7");
		when(shareMapper.selectByPrimaryKey("share-a")).thenReturn(share);
		ApiDocShareModuleRequest request = new ApiDocShareModuleRequest();
		request.setShareId("share-b");

		try (var translator = mockStatic(Translator.class)) {
			translator.when(() -> Translator.get("no_permission_to_resource")).thenReturn("denied");
			assertThrows(MSException.class, () -> service.getShareTree(request, "secret-capability"));
		}
		verifyNoInteractions(projectMapper, apiTestService);
	}

	@Test
	void publicShareIssuesBoundCapability() {
		ApiDocShare share = share("share-a", true);
		share.setIsPrivate(false);
		Project project = new Project();
		project.setName("Project A");
		when(shareMapper.selectByPrimaryKey("share-a")).thenReturn(share);
		when(projectMapper.selectByPrimaryKey("project-a")).thenReturn(project);

		ApiDocShareDetail detail = service.detail("share-a");

		assertFalse(detail.getInvalid());
		assertNotNull(detail.getAccessToken());
		assertTrue(detail.getAccessToken().length() >= 43);
		verify(valueOperations).set(argThat((String key) -> key.startsWith("api:doc:share:access:")
				&& !key.contains(detail.getAccessToken())), eq("share-a:7"), any(Duration.class));
	}

	@Test
	void passwordCheckIssuesNoCapabilityOnMismatch() {
		ApiDocShare share = share("share-a", true);
		share.setIsPrivate(true);
		share.setPassword("123456");
		when(shareMapper.selectByPrimaryKey("share-a")).thenReturn(share);
		ApiDocShareCheckRequest request = new ApiDocShareCheckRequest();
		request.setDocShareId("share-a");
		request.setPassword("654321");

		assertNull(service.check(request));
		verify(valueOperations, never()).set(anyString(), anyString(), any(Duration.class));
	}

	@Test
	void matchingPasswordIssuesCapability() {
		ApiDocShare share = share("share-a", true);
		share.setIsPrivate(true);
		share.setPassword("123456");
		when(shareMapper.selectByPrimaryKey("share-a")).thenReturn(share);
		ApiDocShareCheckRequest request = new ApiDocShareCheckRequest();
		request.setDocShareId("share-a");
		request.setPassword("123456");

		String accessToken = service.check(request);

		assertNotNull(accessToken);
		assertTrue(accessToken.length() >= 43);
		verify(valueOperations).set(argThat((String key) -> key.startsWith("api:doc:share:access:")
				&& !key.contains(accessToken)), eq("share-a:7"), any(Duration.class));
	}

	@Test
	void privateShareWithoutPasswordIssuesNoCapability() {
		ApiDocShare share = share("share-a", true);
		share.setIsPrivate(true);
		share.setPassword("");
		when(shareMapper.selectByPrimaryKey("share-a")).thenReturn(share);
		ApiDocShareCheckRequest request = new ApiDocShareCheckRequest();
		request.setDocShareId("share-a");

		assertNull(service.check(request));
		verify(valueOperations, never()).set(anyString(), anyString(), any(Duration.class));
	}

	@Test
	void exportRejectsDefinitionOutsideShare() {
		ApiDocShare share = share("share-a", true);
		when(valueOperations.get(anyString())).thenReturn("share-a:7");
		when(shareMapper.selectByPrimaryKey("share-a")).thenReturn(share);
		when(definitionMapper.getIdsByShareParam("project-a", "ALL", null, null, List.of())).thenReturn(List.of("definition-a"));
		ApiDocShareExportRequest request = exportRequest(List.of("definition-b"));

		try (var translator = mockStatic(Translator.class)) {
			translator.when(() -> Translator.get("no_permission_to_resource")).thenReturn("denied");
			assertThrows(MSException.class, () -> service.export(request, "Swagger", "secret-capability"));
		}
		verifyNoInteractions(exportService);
	}

	@Test
	void exportRequiresSharePermission() {
		ApiDocShare share = share("share-a", false);
		when(valueOperations.get(anyString())).thenReturn("share-a:7");
		when(shareMapper.selectByPrimaryKey("share-a")).thenReturn(share);

		try (var translator = mockStatic(Translator.class)) {
			translator.when(() -> Translator.get("no_permission_to_resource")).thenReturn("denied");
			assertThrows(MSException.class, () -> service.export(
					exportRequest(List.of("definition-a")), "Swagger", "secret-capability"));
		}
		verifyNoInteractions(definitionMapper, exportService);
	}

	@Test
	void exportPreservesAuthorizedSelectionAndScope() {
		ApiDocShare share = share("share-a", true);
		Project project = new Project();
		project.setOrganizationId("organization-a");
		ProtocolDTO protocol = new ProtocolDTO();
		protocol.setProtocol("HTTP");
		when(valueOperations.get(anyString())).thenReturn("share-a:7");
		when(shareMapper.selectByPrimaryKey("share-a")).thenReturn(share);
		when(definitionMapper.getIdsByShareParam("project-a", "ALL", null, null, List.of())).thenReturn(List.of("definition-a"));
		when(projectMapper.selectByPrimaryKey("project-a")).thenReturn(project);
		when(apiTestService.getProtocols("organization-a")).thenReturn(List.of(protocol));
		when(exportService.exportApiDefinition(any(), eq("Swagger"), eq("creator-a"))).thenReturn("task-a");
		ApiDocShareExportRequest request = exportRequest(List.of("definition-a"));

		assertEquals("task-a", service.export(request, "Swagger", "secret-capability"));
		assertEquals("project-a", request.getProjectId());
		assertEquals(List.of("definition-a"), request.getSelectIds());
		assertFalse(request.isSelectAll());
		verify(exportService).exportApiDefinition(request, "Swagger", "creator-a");
		verify(valueOperations).set(eq("api:doc:share:export:task:task-a"), eq("share-a:7"), any(Duration.class));
		verify(valueOperations).setIfAbsent(
				eq("api:doc:share:export:file:file-a"), eq("share-a:7"), any(Duration.class));
	}

	@Test
	void exportRejectsReusedFileIdentity() {
		ApiDocShare share = share("share-a", true);
		Project project = new Project();
		project.setOrganizationId("organization-a");
		when(valueOperations.get(anyString())).thenReturn("share-a:7");
		when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
		when(shareMapper.selectByPrimaryKey("share-a")).thenReturn(share);
		when(definitionMapper.getIdsByShareParam("project-a", "ALL", null, null, List.of())).thenReturn(List.of("definition-a"));
		when(projectMapper.selectByPrimaryKey("project-a")).thenReturn(project);
		when(apiTestService.getProtocols("organization-a")).thenReturn(List.of());

		try (var translator = mockStatic(Translator.class)) {
			translator.when(() -> Translator.get("no_permission_to_resource")).thenReturn("denied");
			assertThrows(MSException.class, () -> service.export(
					exportRequest(List.of("definition-a")), "Swagger", "secret-capability"));
		}
		verify(exportService, never()).exportApiDefinition(any(), anyString(), anyString());
	}

	private ApiDocShare share(String id, boolean allowExport) {
		ApiDocShare share = new ApiDocShare();
		share.setId(id);
		share.setProjectId("project-a");
		share.setCreateUser("creator-a");
		share.setUpdateTime(7L);
		share.setInvalidTime(Long.MAX_VALUE);
		share.setAllowExport(allowExport);
		share.setApiRange(ApiDocShareService.RANGE_ALL);
		return share;
	}

	private ApiDocShareExportRequest exportRequest(List<String> ids) {
		ApiDocShareExportRequest request = new ApiDocShareExportRequest();
		request.setShareId("share-a");
		request.setProjectId("attacker-project");
		request.setFileId("file-a");
		request.setSelectIds(ids);
		request.setSelectAll(false);
		return request;
	}
}
