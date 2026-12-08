package io.metersphere.system.security;

import io.metersphere.sdk.util.CodingUtils;
import io.metersphere.sdk.util.CommonBeanFactory;
import io.metersphere.system.domain.UserKey;
import io.metersphere.system.service.UserKeyService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class ApiKeyHandlerTests {

    private static final String ACCESS_KEY = "access-key-12345";
    private static final String SECRET_KEY = "secret-key-12345";
    private static final String USER_ID = "api-user";

    @Test
    void malformedAndPlaintextSignaturesCannotAuthenticate() {
        UserKeyService service = serviceWithEnabledKey();
        try (var beans = mockStatic(CommonBeanFactory.class)) {
            beans.when(() -> CommonBeanFactory.getBean(UserKeyService.class)).thenReturn(service);

            assertThrows(RuntimeException.class,
                    () -> ApiKeyHandler.getUser(ACCESS_KEY, "malformed-signature"));
            assertThrows(RuntimeException.class,
                    () -> ApiKeyHandler.getUser(ACCESS_KEY,
                            ACCESS_KEY + "|nonce|" + System.currentTimeMillis()));
        }
    }

    @Test
    void encryptedStructuredSignatureStillAuthenticates() {
        UserKeyService service = serviceWithEnabledKey();
        String signature = CodingUtils.aesEncrypt(
                ACCESS_KEY + "|nonce|" + System.currentTimeMillis(), SECRET_KEY, ACCESS_KEY);
        try (var beans = mockStatic(CommonBeanFactory.class)) {
            beans.when(() -> CommonBeanFactory.getBean(UserKeyService.class)).thenReturn(service);

            assertEquals(USER_ID, ApiKeyHandler.getUser(ACCESS_KEY, signature));
        }
    }

    @Test
    void directSecretCompatibilityRequiresExactSecret() {
        UserKeyService service = serviceWithEnabledKey();
        try (var beans = mockStatic(CommonBeanFactory.class)) {
            beans.when(() -> CommonBeanFactory.getBean(UserKeyService.class)).thenReturn(service);

            assertEquals(USER_ID, ApiKeyHandler.getUser(ACCESS_KEY, SECRET_KEY));
            assertThrows(RuntimeException.class,
                    () -> ApiKeyHandler.getUser(ACCESS_KEY, SECRET_KEY + "x"));
        }
    }

    private UserKeyService serviceWithEnabledKey() {
        UserKey userKey = new UserKey();
        userKey.setAccessKey(ACCESS_KEY);
        userKey.setSecretKey(SECRET_KEY);
        userKey.setCreateUser(USER_ID);
        userKey.setEnable(true);
        userKey.setForever(true);
        UserKeyService service = mock(UserKeyService.class);
        when(service.getUserKey(ACCESS_KEY)).thenReturn(userKey);
        return service;
    }
}
