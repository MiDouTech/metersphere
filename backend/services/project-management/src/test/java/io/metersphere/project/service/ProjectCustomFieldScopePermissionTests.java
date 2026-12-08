package io.metersphere.project.service;

import io.metersphere.project.domain.Project;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.constants.TemplateScopeType;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.domain.CustomField;
import io.metersphere.system.mapper.CustomFieldMapper;
import io.metersphere.system.service.BaseCustomFieldOptionService;
import io.metersphere.system.utils.SessionUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProjectCustomFieldScopePermissionTests {
    private static final String CURRENT_ORGANIZATION_ID = "organization-a";
    private static final String CURRENT_PROJECT_ID = "project-a";
    private static final String TARGET_ORGANIZATION_ID = "organization-b";
    private static final String TARGET_PROJECT_ID = "project-b";
    private static final String FIELD_ID = "field-b";

    private final ProjectCustomFieldService service = new ProjectCustomFieldService();
    private final CustomFieldMapper customFieldMapper = mock(CustomFieldMapper.class);
    private final BaseCustomFieldOptionService optionService = mock(BaseCustomFieldOptionService.class);
    private final CustomField targetField = new CustomField();
    private final Project targetProject = new Project();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "customFieldMapper", customFieldMapper);
        ReflectionTestUtils.setField(service, "baseCustomFieldOptionService", optionService);
        targetField.setId(FIELD_ID);
        targetField.setScopeId(TARGET_PROJECT_ID);
        targetField.setScopeType(TemplateScopeType.PROJECT.name());
        targetField.setInternal(false);
        targetProject.setId(TARGET_PROJECT_ID);
        targetProject.setOrganizationId(TARGET_ORGANIZATION_ID);
        when(customFieldMapper.selectByPrimaryKey(FIELD_ID)).thenReturn(targetField);
    }

    @Test
    void currentProjectReadPermissionCannotReadForeignField() {
        try (var projects = mockStatic(ProjectService.class); var session = mockStatic(SessionUtils.class)) {
            projects.when(() -> ProjectService.checkResourceExist(TARGET_PROJECT_ID)).thenReturn(targetProject);
            grantOnlyCurrentScope(session, PermissionConstants.PROJECT_TEMPLATE_READ);

            assertThrows(MSException.class, () -> service.getCustomFieldDTOWithCheck(FIELD_ID));

            session.verify(() -> SessionUtils.hasPermission(TARGET_ORGANIZATION_ID, TARGET_PROJECT_ID,
                    PermissionConstants.PROJECT_TEMPLATE_READ));
            verifyNoInteractions(optionService);
        }
    }

    @Test
    void organizationFieldCannotUseCollidingProjectIdentifier() {
        targetField.setScopeType(TemplateScopeType.ORGANIZATION.name());

        assertThrows(MSException.class, () -> service.getCustomFieldDTOWithCheck(FIELD_ID));

        verifyNoInteractions(optionService);
    }

    @Test
    void currentProjectAddPermissionCannotCreateForeignField() {
        try (var projects = mockStatic(ProjectService.class); var session = mockStatic(SessionUtils.class)) {
            projects.when(() -> ProjectService.checkResourceExist(TARGET_PROJECT_ID)).thenReturn(targetProject);
            grantOnlyCurrentScope(session, PermissionConstants.PROJECT_TEMPLATE_ADD);

            assertThrows(MSException.class, () -> service.add(targetField, null));

            session.verify(() -> SessionUtils.hasPermission(TARGET_ORGANIZATION_ID, TARGET_PROJECT_ID,
                    PermissionConstants.PROJECT_TEMPLATE_ADD));
            verify(customFieldMapper, never()).insert(any());
        }
    }

    @Test
    void forgedUpdateScopeCannotReplacePersistedOwner() {
        targetField.setScopeId(CURRENT_PROJECT_ID);
        CustomField request = new CustomField();
        request.setId(FIELD_ID);
        request.setScopeId(TARGET_PROJECT_ID);
        Project persistedProject = new Project();
        persistedProject.setId(CURRENT_PROJECT_ID);
        persistedProject.setOrganizationId(CURRENT_ORGANIZATION_ID);
        try (var projects = mockStatic(ProjectService.class); var session = mockStatic(SessionUtils.class)) {
            projects.when(() -> ProjectService.checkResourceExist(CURRENT_PROJECT_ID)).thenReturn(persistedProject);
            session.when(() -> SessionUtils.hasPermission(TARGET_ORGANIZATION_ID, TARGET_PROJECT_ID,
                    PermissionConstants.PROJECT_TEMPLATE_UPDATE)).thenReturn(true);

            assertThrows(MSException.class, () -> service.update(request, null));

            session.verify(() -> SessionUtils.hasPermission(CURRENT_ORGANIZATION_ID, CURRENT_PROJECT_ID,
                    PermissionConstants.PROJECT_TEMPLATE_UPDATE));
            verify(customFieldMapper, never()).updateByPrimaryKeySelective(any());
        }
    }

    @Test
    void currentProjectDeletePermissionCannotDeleteForeignField() {
        try (var projects = mockStatic(ProjectService.class); var session = mockStatic(SessionUtils.class)) {
            projects.when(() -> ProjectService.checkResourceExist(TARGET_PROJECT_ID)).thenReturn(targetProject);
            grantOnlyCurrentScope(session, PermissionConstants.PROJECT_TEMPLATE_DELETE);

            assertThrows(MSException.class, () -> service.delete(FIELD_ID));

            session.verify(() -> SessionUtils.hasPermission(TARGET_ORGANIZATION_ID, TARGET_PROJECT_ID,
                    PermissionConstants.PROJECT_TEMPLATE_DELETE));
            verify(customFieldMapper, never()).deleteByPrimaryKey(FIELD_ID);
        }
    }

    private void grantOnlyCurrentScope(org.mockito.MockedStatic<SessionUtils> session, String permission) {
        session.when(() -> SessionUtils.hasPermission(CURRENT_ORGANIZATION_ID, CURRENT_PROJECT_ID, permission))
                .thenReturn(true);
    }
}
