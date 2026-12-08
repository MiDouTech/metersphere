package io.metersphere.api.service;

import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.LogUtils;
import io.metersphere.system.controller.handler.result.MsHttpResultCode;
import io.metersphere.system.utils.SessionUtils;

/**
 * Limits host-language common-script execution to principals that may both execute the project
 * function and administer the shared resource-pool infrastructure where it will run.
 */
public final class CommonScriptExecutionPolicy {

    private CommonScriptExecutionPolicy() {
    }

    public static void verifyAdministrativeGrant(String projectId) {
        String organizationId = SessionUtils.getCurrentOrganizationId();
        boolean canExecuteProjectScript = SessionUtils.hasPermission(organizationId, projectId,
                PermissionConstants.PROJECT_CUSTOM_FUNCTION_EXECUTE);
        boolean canAdministerResourcePool = SessionUtils.hasPermission(null, null,
                PermissionConstants.SYSTEM_TEST_RESOURCE_POOL_READ_UPDATE);
        if (canExecuteProjectScript && canAdministerResourcePool) {
            return;
        }

        LogUtils.warn("COMMON_SCRIPT_EXECUTION_FORBIDDEN projectId: {}, userId: {}",
                projectId, SessionUtils.getUserId());
        throw new MSException(MsHttpResultCode.FORBIDDEN, "当前账号无权执行公共脚本");
    }
}
