package io.metersphere.api.socket;

import io.metersphere.api.service.ApiDebugChannelTickets;
import io.metersphere.sdk.util.WebSocketUtils;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebSocketHandlerTest {
    private static final String REPORT_ID = "0123456789abcdef0123456789abcdef";
    private final WebSocketHandler handler = new WebSocketHandler();
    private Session registered;

    @AfterEach
    void clearChannel() {
        WebSocketUtils.onClose(REPORT_ID, registered);
    }

    @Test
    void authorizedConnectionReceivesConnectMessage() throws IOException {
        Session session = session();
        registered = session;

        handler.openAuthorizedSession(REPORT_ID, session, claims(REPORT_ID));

        verify(session).setMaxTextMessageBufferSize(1024);
        verify(session).setMaxIdleTimeout(180000);
        verify(session.getAsyncRemote()).sendText(anyString());
        assertTrue(WebSocketUtils.has(REPORT_ID));
    }

    @Test
    void wrongClaimAndDuplicateNeverReplaceRecipient() throws IOException {
        Session victim = session();
        registered = victim;
        handler.openAuthorizedSession(REPORT_ID, victim, claims(REPORT_ID));

        Session wrongClaim = session();
        handler.openAuthorizedSession(REPORT_ID, wrongClaim, claims("fedcba9876543210fedcba9876543210"));
        verify(wrongClaim).close(argThat(reason -> reason.getCloseCode().getCode() == 1008
                && "Debug channel authorization failed".equals(reason.getReasonPhrase())));
        verify(wrongClaim.getAsyncRemote(), never()).sendText(anyString());

        Session duplicate = session();
        handler.openAuthorizedSession(REPORT_ID, duplicate, claims(REPORT_ID));
        verify(duplicate).close(argThat(reason -> reason.getCloseCode().getCode() == 1008
                && "Debug channel already connected".equals(reason.getReasonPhrase())));

        assertTrue(WebSocketUtils.sendMessageSingle(REPORT_ID,
                new io.metersphere.sdk.dto.SocketMsgDTO(REPORT_ID, "", "EXEC_RESULT", "result")));
        verify(victim.getAsyncRemote(), org.mockito.Mockito.atLeast(2)).sendText(anyString());
        verify(duplicate.getAsyncRemote(), never()).sendText(anyString());
    }

    @Test
    void clientMessagesCloseWithoutForwardingPayload() throws IOException {
        Session session = session();

        handler.onMessage(REPORT_ID,
                "{\"reportId\":\"fedcba9876543210fedcba9876543210\",\"msgType\":\"EXEC_RESULT\"}", session);

        verify(session).close(argThat(reason -> reason.getCloseCode().getCode() == 1003
                && "Debug channel is server-push only".equals(reason.getReasonPhrase())));
        verify(session.getAsyncRemote(), never()).sendText(anyString());
    }

    @Test
    void staleCloseCannotRemoveAnotherSession() {
        Session current = session();
        Session stale = session();
        registered = current;
        assertTrue(WebSocketUtils.register(REPORT_ID, current));

        WebSocketUtils.onClose(REPORT_ID, stale);

        assertTrue(WebSocketUtils.has(REPORT_ID));
        assertEquals(1, WebSocketUtils.size());
    }

    private Session session() {
        Session session = mock(Session.class);
        RemoteEndpoint.Async async = mock(RemoteEndpoint.Async.class);
        when(session.isOpen()).thenReturn(true);
        when(session.getAsyncRemote()).thenReturn(async);
        return session;
    }

    private ApiDebugChannelTickets.Claims claims(String reportId) {
        return new ApiDebugChannelTickets.Claims("user", "project", reportId, "session",
                "https://metersphere.example", ApiDebugChannelTickets.PURPOSE);
    }
}
