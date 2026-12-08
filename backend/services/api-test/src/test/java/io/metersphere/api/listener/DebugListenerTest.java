package io.metersphere.api.listener;

import io.metersphere.api.service.ApiEnvironmentService;
import io.metersphere.sdk.constants.KafkaTopicConstants;
import io.metersphere.sdk.dto.SocketMsgDTO;
import io.metersphere.sdk.util.JSON;
import io.metersphere.sdk.util.WebSocketUtils;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DebugListenerTest {
    private static final String REPORT_ID = "0123456789abcdef0123456789abcdef";
    private final DebugListener listener = new DebugListener();
    private final Session session = mock(Session.class);
    private final RemoteEndpoint.Async async = mock(RemoteEndpoint.Async.class);

    @BeforeEach
    void registerRecipient() {
        when(session.isOpen()).thenReturn(true);
        when(session.getAsyncRemote()).thenReturn(async);
        ReflectionTestUtils.setField(listener, "apiEnvironmentService", mock(ApiEnvironmentService.class));
        WebSocketUtils.register(REPORT_ID, session);
    }

    @AfterEach
    void removeRecipient() {
        WebSocketUtils.onClose(REPORT_ID, session);
    }

    @Test
    void matchingKafkaKeyRoutesLegitimateResult() {
        SocketMsgDTO result = new SocketMsgDTO(REPORT_ID, "result", "EXEC_RESULT", "result");
        ConsumerRecord<Object, String> record = new ConsumerRecord<>(KafkaTopicConstants.API_REPORT_DEBUG_TOPIC,
                0, 0, REPORT_ID, JSON.toJSONString(result));

        listener.debugConsume(record);

        verify(async).sendText(anyString());
    }

    @Test
    void mismatchedBodyReportCannotSelectRecipient() {
        SocketMsgDTO forged = new SocketMsgDTO("fedcba9876543210fedcba9876543210", "forged",
                "EXEC_RESULT", "forged");
        ConsumerRecord<Object, String> record = new ConsumerRecord<>(KafkaTopicConstants.API_REPORT_DEBUG_TOPIC,
                0, 0, REPORT_ID, JSON.toJSONString(forged));

        listener.debugConsume(record);

        verify(async, never()).sendText(anyString());
    }
}
