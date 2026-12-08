package io.metersphere.system.service;

import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.constants.TemplateScopeType;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.domain.CustomField;
import io.metersphere.system.mapper.CustomFieldMapper;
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

class OrganizationCustomFieldScopePermissionTests {
    private static final String CURRENT_ORGANIZATION_ID = "organization-a";
    private static final String TARGET_ORGANIZATION_ID = "organization-b";
    private static final String FIELD_ID = "field-b";

    private final OrganizationCustomFieldService service = new OrganizationCustomFieldService();
    private final CustomFieldMapper customFieldMapper = mock(CustomFieldMapper.class);
    private final BaseCustomFieldOptionService optionService = mock(BaseCustomFieldOptionService.class);
    private final CustomField targetField = new CustomField();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "customFieldMapper", customFieldMapper);
        ReflectionTestUtils.setField(service, "baseCustomFieldOptionService", optionService);
        targetField.setId(FIELD_ID);
        targetField.setScopeId(TARGET_ORGANIZATION_ID);
        targetField.setScopeType(TemplateScopeType.ORGANIZATION.name());
        targetField.setInternal(false);
        when(customFieldMapper.selectByPrimaryKey(FIELD_ID)).thenReturn(targetField);
    }

    @Test
    void currentOrganizationReadPermissionCannotReadForeignField() {
        try (var organizations = mockStatic(OrganizationService.class); var session = mockStatic(SessionUtils.class)) {
            organizations.when(() -> OrganizationService.checkResourceExist(TARGET_ORGANIZATION_ID))
                    .thenReturn(new io.metersphere.system.domain.Organization());
            grantOnlyCurrentScope(session, PermissionConstants.ORGANIZATION_TEMPLATE_READ);

            assertThrows(MSException.class, () -> service.getCustomFieldDTOWithCheck(FIELD_ID));

            session.verify(() -> SessionUtils.hasPermission(TARGET_ORGANIZATION_ID, null,
                    PermissionConstants.ORGANIZATION_TEMPLATE_READ));
            verifyNoInteractions(optionService);
        }
    }

    @Test
    void projectFieldCannotUseCollidingOrganizationIdentifier() {
        targetField.setScopeType(TemplateScopeType.PROJECT.name());

        assertThrows(MSException.class, () -> service.getCustomFieldDTOWithCheck(FIELD_ID));

        verifyNoInteractions(optionService);
    }

    @Test
    void currentOrganizationAddPermissionCannotCreateForeignField() {
        try (var organizations = mockStatic(OrganizationService.class); var session = mockStatic(SessionUtils.class)) {
            organizations.when(() -> OrganizationService.checkResourceExist(TARGET_ORGANIZATION_ID))
                    .thenReturn(new io.metersphere.system.domain.Organization());
            grantOnlyCurrentScope(session, PermissionConstants.ORGANIZATION_TEMPLATE_ADD);

            assertThrows(MSException.class, () -> service.add(targetField, null));

            session.verify(() -> SessionUtils.hasPermission(TARGET_ORGANIZATION_ID, null,
                    PermissionConstants.ORGANIZATION_TEMPLATE_ADD));
            verify(customFieldMapper, never()).insert(any());
        }
    }

    @Test
    void forgedUpdateScopeCannotReplacePersistedOwner() {
        targetField.setScopeId(CURRENT_ORGANIZATION_ID);
        CustomField request = new CustomField();
        request.setId(FIELD_ID);
        request.setScopeId(TARGET_ORGANIZATION_ID);
        try (var organizations = mockStatic(OrganizationService.class); var session = mockStatic(SessionUtils.class)) {
            organizations.when(() -> OrganizationService.checkResourceExist(CURRENT_ORGANIZATION_ID))
                    .thenReturn(new io.metersphere.system.domain.Organization());
            session.when(() -> SessionUtils.hasPermission(TARGET_ORGANIZATION_ID, null,
                    PermissionConstants.ORGANIZATION_TEMPLATE_UPDATE)).thenReturn(true);

            assertThrows(MSException.class, () -> service.update(request, null));

            session.verify(() -> SessionUtils.hasPermission(CURRENT_ORGANIZATION_ID, null,
                    PermissionConstants.ORGANIZATION_TEMPLATE_UPDATE));
            verify(customFieldMapper, never()).updateByPrimaryKeySelective(any());
        }
    }

    @Test
    void currentOrganizationDeletePermissionCannotDeleteForeignField() {
        try (var organizations = mockStatic(OrganizationService.class); var session = mockStatic(SessionUtils.class)) {
            organizations.when(() -> OrganizationService.checkResourceExist(TARGET_ORGANIZATION_ID))
                    .thenReturn(new io.metersphere.system.domain.Organization());
            grantOnlyCurrentScope(session, PermissionConstants.ORGANIZATION_TEMPLATE_DELETE);

            assertThrows(MSException.class, () -> service.delete(FIELD_ID));

            session.verify(() -> SessionUtils.hasPermission(TARGET_ORGANIZATION_ID, null,
                    PermissionConstants.ORGANIZATION_TEMPLATE_DELETE));
            verify(customFieldMapper, never()).deleteByPrimaryKey(FIELD_ID);
        }
    }

    private void grantOnlyCurrentScope(org.mockito.MockedStatic<SessionUtils> session, String permission) {
        session.when(() -> SessionUtils.hasPermission(CURRENT_ORGANIZATION_ID, null, permission)).thenReturn(true);
    }
}
