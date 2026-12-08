package io.metersphere.sdk.util;

import io.metersphere.sdk.dto.SocketMsgDTO;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import org.apache.commons.lang3.StringUtils;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public class WebSocketUtils {
    private static final Map<String, Session> ONLINE_USER_SESSIONS = new ConcurrentHashMap<>();

    /** A report channel has exactly one authorized recipient; a second connection never replaces it. */
    public static boolean register(String reportId, Session session) {
        if (StringUtils.isBlank(reportId) || session == null || !session.isOpen()) {
            return false;
        }
        while (true) {
            Session current = ONLINE_USER_SESSIONS.putIfAbsent(reportId, session);
            if (current == null || current == session) {
                return true;
            }
            if (current.isOpen() || !ONLINE_USER_SESSIONS.remove(reportId, current)) {
                return false;
            }
        }
    }

    // 单用户推送
    public static void sendMessage(Session session, SocketMsgDTO message) {
        if (session == null) {
            return;
        }
        // 替换了web容器后 jetty没有设置永久有效的参数，这里暂时设置超时时间为一天
        session.setMaxIdleTimeout(86400000L);
        RemoteEndpoint.Async async = session.getAsyncRemote();
        if (async == null) {
            return;
        }
        async.sendText(JSON.toJSONString(message));
    }

    // 单用户推送
    public static boolean sendMessageSingle(String reportId, SocketMsgDTO dto) {
        if (StringUtils.isBlank(reportId) || dto == null || !Objects.equals(reportId, dto.getReportId())) {
            return false;
        }
        Session session = ONLINE_USER_SESSIONS.get(reportId);
        if (session == null) {
            return false;
        }
        sendMessage(session, dto);
        return true;
    }

    // 全用户推送
    public static void sendMessageAll(SocketMsgDTO message) {
        ONLINE_USER_SESSIONS.forEach((sessionId, session) -> {
            sendMessage(session, message);
        });
    }

    public static boolean has(String key) {
        return StringUtils.isNotEmpty(key) && ONLINE_USER_SESSIONS.containsKey(key);
    }

    public static int size() {
        return ONLINE_USER_SESSIONS.size();
    }

    // 只允许连接移除自身，避免旧连接关闭时删除后续会话。
    public static void onClose(String reportId, Session session) {
        try {
            if (StringUtils.isNotBlank(reportId) && session != null) {
                ONLINE_USER_SESSIONS.remove(reportId, session);
            }
        } catch (Exception e) {
            LogUtils.error("移除 socket 会话失败，原因类型：{}", e.getClass().getSimpleName());
        }
    }
}
