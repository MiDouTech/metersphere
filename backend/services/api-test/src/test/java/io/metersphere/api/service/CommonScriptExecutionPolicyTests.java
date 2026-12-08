package io.metersphere.api.service;

import io.metersphere.project.dto.customfunction.request.CustomFunctionRunRequest;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.controller.handler.result.MsHttpResultCode;
import io.metersphere.system.utils.SessionUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mockStatic;

class CommonScriptExecutionPolicyTests {

    @Test
    void projectMemberIsRejectedBeforeScriptStaging() {
        CustomFunctionRunRequest request = new CustomFunctionRunRequest();
        request.setProjectId("project");

        try (var session = mockStatic(SessionUtils.class)) {
            session.when(SessionUtils::getCurrentOrganizationId).thenReturn("organization");
            session.when(() -> SessionUtils.hasPermission("organization", "project",
                    PermissionConstants.PROJECT_CUSTOM_FUNCTION_EXECUTE)).thenReturn(true);
            session.when(() -> SessionUtils.hasPermission(null, null,
                    PermissionConstants.SYSTEM_TEST_RESOURCE_POOL_READ_UPDATE)).thenReturn(false);

            MSException exception = assertThrows(MSException.class,
                    () -> new ApiExecuteService().runScript(request));

            assertEquals(MsHttpResultCode.FORBIDDEN, exception.getErrorCode());
        }
    }

    @Test
    void infrastructureAdministratorWithoutProjectGrantIsRejected() {
        CustomFunctionRunRequest request = new CustomFunctionRunRequest();
        request.setProjectId("project");

        try (var session = mockStatic(SessionUtils.class)) {
            session.when(SessionUtils::getCurrentOrganizationId).thenReturn("organization");
            session.when(() -> SessionUtils.hasPermission("organization", "project",
                    PermissionConstants.PROJECT_CUSTOM_FUNCTION_EXECUTE)).thenReturn(false);
            session.when(() -> SessionUtils.hasPermission(null, null,
                    PermissionConstants.SYSTEM_TEST_RESOURCE_POOL_READ_UPDATE)).thenReturn(true);

            MSException exception = assertThrows(MSException.class,
                    () -> new ApiExecuteService().runScript(request));

            assertEquals(MsHttpResultCode.FORBIDDEN, exception.getErrorCode());
        }
    }

    @Test
    void infrastructureAdministratorRetainsScriptExecutionAccess() {
        try (var session = mockStatic(SessionUtils.class)) {
            session.when(SessionUtils::getCurrentOrganizationId).thenReturn("organization");
            session.when(() -> SessionUtils.hasPermission("organization", "project",
                    PermissionConstants.PROJECT_CUSTOM_FUNCTION_EXECUTE)).thenReturn(true);
            session.when(() -> SessionUtils.hasPermission(null, null,
                    PermissionConstants.SYSTEM_TEST_RESOURCE_POOL_READ_UPDATE)).thenReturn(true);

            assertDoesNotThrow(() -> CommonScriptExecutionPolicy.verifyAdministrativeGrant("project"));
        }
    }
}
