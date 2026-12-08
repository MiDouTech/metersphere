package io.metersphere.api.socket;

import io.metersphere.api.service.ApiDebugChannelTickets;
import io.metersphere.sdk.constants.MsgType;
import io.metersphere.sdk.dto.SocketMsgDTO;
import io.metersphere.sdk.util.CommonBeanFactory;
import io.metersphere.sdk.util.JSON;
import io.metersphere.sdk.util.LogUtils;
import io.metersphere.sdk.util.WebSocketUtils;
import jakarta.websocket.CloseReason;
import jakarta.websocket.HandshakeResponse;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnMessage;
import jakarta.websocket.OnOpen;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.PathParam;
import jakarta.websocket.server.ServerEndpoint;
import jakarta.websocket.server.ServerEndpointConfig;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ServerEndpoint(value = "/ws/api/{reportId}", subprotocols = ApiDebugChannelTickets.PROTOCOL,
        configurator = WebSocketHandler.TicketConfigurator.class)
public class WebSocketHandler {
    private static final int MAX_CLIENT_MESSAGE_BYTES = 1024;
    private static final long HANDSHAKE_GRANT_TTL_MILLIS = 15000;
    private static final Map<String, HandshakeGrant> HANDSHAKE_GRANTS = new ConcurrentHashMap<>();
    private static final CloseReason UNAUTHORIZED = new CloseReason(CloseReason.CloseCodes.VIOLATED_POLICY,
            "Debug channel authorization failed");
    private static final CloseReason DUPLICATE = new CloseReason(CloseReason.CloseCodes.VIOLATED_POLICY,
            "Debug channel already connected");
    private static final CloseReason SERVER_ONLY = new CloseReason(CloseReason.CloseCodes.CANNOT_ACCEPT,
            "Debug channel is server-push only");

    /** The ticket is consumed before upgrade; the grant bridges the JSR handshake to {@link OnOpen}. */
    public static class TicketConfigurator extends ServerEndpointConfig.Configurator {
        @Override
        public void modifyHandshake(ServerEndpointConfig config, HandshakeRequest request, HandshakeResponse response) {
            ApiDebugChannelTickets tickets = CommonBeanFactory.getBean(ApiDebugChannelTickets.class);
            String reportId = reportId(request.getRequestURI());
            List<String> protocols = protocols(request.getHeaders());
            String origin = singleHeader(request.getHeaders(), "Origin");
            if (tickets == null || protocols.size() != 2 || !ApiDebugChannelTickets.PROTOCOL.equals(protocols.get(0))
                    || !protocols.get(1).startsWith("ticket.")) {
                throw ApiDebugChannelTickets.denied();
            }
            ApiDebugChannelTickets.Claims claims = tickets.consume(protocols.get(1).substring(7), reportId, origin);
            long now = System.currentTimeMillis();
            HANDSHAKE_GRANTS.entrySet().removeIf(entry -> entry.getValue().expiresAt() <= now);
            if (HANDSHAKE_GRANTS.putIfAbsent(reportId,
                    new HandshakeGrant(claims, now + HANDSHAKE_GRANT_TTL_MILLIS)) != null) {
                throw ApiDebugChannelTickets.denied();
            }
        }

        @Override
        public String getNegotiatedSubprotocol(List<String> supported, List<String> requested) {
            return requested.size() == 2 && ApiDebugChannelTickets.PROTOCOL.equals(requested.get(0))
                    && requested.get(1).startsWith("ticket.") ? ApiDebugChannelTickets.PROTOCOL : "";
        }

        private static String reportId(URI uri) {
            String path = uri == null ? null : uri.getPath();
            int separator = path == null ? -1 : path.lastIndexOf('/');
            String reportId = separator < 0 ? null : path.substring(separator + 1);
            if (reportId == null || !reportId.matches("[a-f0-9]{32}")) {
                throw ApiDebugChannelTickets.denied();
            }
            return reportId;
        }

        private static List<String> protocols(Map<String, List<String>> headers) {
            String value = singleHeader(headers, "Sec-WebSocket-Protocol");
            if (value == null || value.length() > 160) {
                return List.of();
            }
            List<String> result = new ArrayList<>();
            for (String protocol : value.split(",", -1)) {
                result.add(protocol.trim());
            }
            return result;
        }

        private static String singleHeader(Map<String, List<String>> headers, String name) {
            for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                if (name.equalsIgnoreCase(entry.getKey()) && entry.getValue() != null && entry.getValue().size() == 1) {
                    return entry.getValue().getFirst();
                }
            }
            return null;
        }
    }

    @OnOpen
    public void openSession(@PathParam("reportId") String reportId, Session session) throws IOException {
        HandshakeGrant grant = HANDSHAKE_GRANTS.remove(reportId);
        if (grant == null || grant.expiresAt() <= System.currentTimeMillis()) {
            close(session, UNAUTHORIZED);
            return;
        }
        openAuthorizedSession(reportId, session, grant.claims());
    }

    void openAuthorizedSession(String reportId, Session session, ApiDebugChannelTickets.Claims claims) throws IOException {
        if (claims == null || !reportId.equals(claims.reportId()) || !ApiDebugChannelTickets.PURPOSE.equals(claims.purpose())) {
            close(session, UNAUTHORIZED);
            return;
        }
        session.setMaxTextMessageBufferSize(MAX_CLIENT_MESSAGE_BYTES);
        session.setMaxIdleTimeout(180000);
        if (!WebSocketUtils.register(reportId, session)) {
            close(session, DUPLICATE);
            return;
        }
        RemoteEndpoint.Async async = session.getAsyncRemote();
        if (async == null) {
            WebSocketUtils.onClose(reportId, session);
            close(session, UNAUTHORIZED);
            return;
        }
        async.sendText(JSON.toJSONString(new SocketMsgDTO(reportId, "", MsgType.CONNECT.name(), MsgType.CONNECT.name())));
        LogUtils.info("API 调试结果通道已连接，reportId={}，当前连接数={}", reportId, WebSocketUtils.size());
    }

    @OnMessage
    public void onMessage(@PathParam("reportId") String reportId, String message, Session session) throws IOException {
        LogUtils.warn("API 调试结果通道拒绝客户端消息，reportId={}，长度={}", reportId,
                message == null ? 0 : message.length());
        close(session, SERVER_ONLY);
    }

    @OnClose
    public void onClose(@PathParam("reportId") String reportId, Session session) {
        WebSocketUtils.onClose(reportId, session);
        LogUtils.info("API 调试结果通道已断开，reportId={}，当前连接数={}", reportId, WebSocketUtils.size());
    }

    @OnError
    public void onError(@PathParam("reportId") String reportId, Session session, Throwable throwable) throws IOException {
        WebSocketUtils.onClose(reportId, session);
        LogUtils.error("API 调试结果通道异常，reportId={}，原因类型={}", reportId,
                throwable == null ? "Unknown" : throwable.getClass().getSimpleName());
        close(session, new CloseReason(CloseReason.CloseCodes.UNEXPECTED_CONDITION, "Debug channel error"));
    }

    @Scheduled(fixedRate = 60000)
    public void heartbeatCheck() {
        WebSocketUtils.sendMessageAll(
                new SocketMsgDTO(MsgType.HEARTBEAT.name(), MsgType.HEARTBEAT.name(), MsgType.HEARTBEAT.name(), "heartbeat check")
        );
    }

    private static void close(Session session, CloseReason reason) throws IOException {
        if (session != null && session.isOpen()) {
            session.close(reason);
        }
    }

    private record HandshakeGrant(ApiDebugChannelTickets.Claims claims, long expiresAt) {
    }
}
