package io.metersphere.project.service;

import io.metersphere.project.controller.ProjectController;
import io.metersphere.system.utils.SessionUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import io.metersphere.project.domain.Project;
import io.metersphere.project.mapper.ProjectMapper;
import io.metersphere.system.domain.Organization;
import io.metersphere.system.dto.ProjectDTO;
import io.metersphere.system.dto.permission.UserUiPermissionsDTO;
import io.metersphere.system.dto.user.UserDTO;
import io.metersphere.system.mapper.OrganizationMapper;
import io.metersphere.system.service.PermissionUiService;
import io.metersphere.system.service.UserLoginService;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class ProjectContextTests {
    @Mock ProjectMapper projects;
    @Mock OrganizationMapper organizations;
    @Mock UserLoginService login;
    @Mock PermissionUiService ui;
    @Spy @InjectMocks ProjectService service;

    private void target() {
        doReturn(true).when(service).canAccessProject("B", "u");
        Project project = new Project();
        project.setEnable(true);
        project.setOrganizationId("org");
        when(projects.selectByPrimaryKey("B")).thenReturn(project);
    }

    @Test void targetPermissionsAndNoPreferenceWrite() {
        target();
        Organization org = new Organization();
        org.setEnable(true);
        when(organizations.selectByPrimaryKey("org")).thenReturn(org);
        ProjectDTO dto = new ProjectDTO();
        dto.setOrganizationId("org");
        dto.setModuleIds(List.of("caseManagement"));
        doReturn(dto).when(service).getProjectById("B");
        UserDTO user = new UserDTO();
        user.setEnable(true);
        user.setLastProjectId("A");
        when(login.getUserDTO("u")).thenReturn(user);
        when(ui.aggregate(user)).thenAnswer(invocation -> {
            assertEquals("B", user.getLastProjectId());
            assertEquals("org", user.getLastOrganizationId());
            return new UserUiPermissionsDTO();
        });
        var result = service.navigationContext("B", null, "u");
        assertEquals("READY", result.get("status"));
        assertEquals(dto.getModuleIds(), result.get("moduleIds"));
        verify(login).getUserDTO("u");
        verifyNoMoreInteractions(login);
    }

    @Test void mvcUsesAuthenticatedIdentityAndDisablesCaching() throws Exception {
        ProjectController controller = new ProjectController();
        ReflectionTestUtils.setField(controller, "projectService", service);
        doReturn(false).when(service).canAccessProject("B", "u");
        try (var session = mockStatic(SessionUtils.class)) {
            session.when(SessionUtils::getUserId).thenReturn("u");
            MockMvcBuilders.standaloneSetup(controller).build()
                    .perform(get("/project/context/B").accept("application/json").param("orgId", "org").param("userId", "other"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.status").value("PROJECT_ACCESS_DENIED"))
                    .andExpect(jsonPath("$.uiPermissions").doesNotExist());
            verify(service).navigationContext("B", "org", "u");
        }
    }

    @Test void disabledOrganization() {
        target();
        Organization org = new Organization();
        org.setEnable(false);
        when(organizations.selectByPrimaryKey("org")).thenReturn(org);
        assertEquals("PROJECT_UNAVAILABLE", service.navigationContext("B", "org", "u").get("status"));
        verifyNoInteractions(login, ui);
    }

    @Test void rejectMismatch() {
        target();
        assertEquals("INVALID_PROJECT_CONTEXT", service.navigationContext("B", "wrong", "u").get("status"));
        verifyNoInteractions(login, ui);
    }

    @Test void denyWithoutReadingPermissions() {
        doReturn(false).when(service).canAccessProject("B", "u");
        assertEquals("PROJECT_ACCESS_DENIED", service.navigationContext("B", null, "u").get("status"));
        verifyNoInteractions(login, ui);
    }

    @Test void safeFailure() {
        doThrow(new RuntimeException("private-value")).when(service).canAccessProject("B", "u");
        var result = service.navigationContext("B", null, "u");
        assertEquals("PERMISSION_LOAD_FAILED", result.get("status"));
        assertNotNull(result.get("traceId"));
        assertFalse(result.toString().contains("private-value"));
    }
}
