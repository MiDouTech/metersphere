package io.metersphere.system.service;

import io.metersphere.sdk.exception.MSException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SystemParameterSecurityTests {

    @Test
    void canonicalizesSupportedOrigins() {
        assertEquals("https://example.com", SystemParameterService.normalizeBaseUrl(" HTTPS://Example.COM:443/ "));
        assertEquals("http://example.com:8080", SystemParameterService.normalizeBaseUrl("http://Example.COM:8080"));
    }

    @Test
    void rejectsValuesThatAreNotOrigins() {
        List.of(
                "javascript:alert(1)",
                "https://example.com@attacker.example",
                "https://example.com/path",
                "https://example.com?redirect=https://attacker.example",
                "https://example.com/#fragment",
                "https://example.com\" onclick=\"alert(1)"
        ).forEach(value -> assertThrows(MSException.class,
                () -> SystemParameterService.normalizeBaseUrl(value)));
    }

    @Test
    void escapesInvitationHtmlWithoutChangingValidLinks() {
        UserInviteService service = new UserInviteService();
        String validMessage, escapedMessage;
        // This unit test has no Spring context. Keep translation local to the test thread.
        try (var messages = org.mockito.Mockito.mockStatic(io.metersphere.sdk.util.Translator.class)) {
            messages.when(() -> io.metersphere.sdk.util.Translator.get(org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> call.getArgument(0, String.class));
            validMessage = service.genInviteMessage("administrator", "invite-1", "https://example.com");
            escapedMessage = service.genInviteMessage("<img src=x onerror=alert(1)>", "invite-1",
                    "https://example.com\" onclick=\"alert(1)");
        }

        assertTrue(validMessage.contains("href=\"https://example.com/#/invite?inviteId=invite-1\""));
        assertFalse(escapedMessage.contains("<img src=x"));
        assertFalse(escapedMessage.contains("\" onclick=\""));
        assertTrue(escapedMessage.contains("&lt;img src=x onerror=alert(1)&gt;"));
        assertTrue(escapedMessage.contains("&quot; onclick=&quot;"));
    }
}
