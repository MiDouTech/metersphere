package io.metersphere.api.service;

import io.metersphere.sdk.constants.SessionConstants;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import io.metersphere.sdk.util.LogUtils;
import io.metersphere.system.controller.handler.result.MsHttpResultCode;
import io.metersphere.system.dto.sdk.SessionUser;
import io.metersphere.system.security.SessionLifetime;
import jakarta.annotation.Resource;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** One-time credentials and ownership reservations for server-pushed API debug results. */
@Service
public class ApiDebugChannelTickets {
    public static final String PROTOCOL = "ms-api-debug-v1";
    public static final String PURPOSE = "API_DEBUG_RESULT";
    public static final int TICKET_TTL_SECONDS = 60;
    static final int CHANNEL_TTL_SECONDS = 86400;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String REPORT_ID_PATTERN = "[a-f0-9]{32}";

    @Resource
    private StringRedisTemplate redis;
    @Resource
    private SessionRepository<? extends Session> sessions;
    @Value("${spring.session.redis.namespace:spring:session}")
    private String namespace = "spring:session";

    public record Claims(String userId, String projectId, String reportId, String sessionId,
                         String origin, String purpose) {
    }

    public record Ticket(String ticket, String reportId, int expiresInSeconds, String protocol) {
    }

    public static final class TicketException extends MSException {
        TicketException(MsHttpResultCode code, String message) {
            super(code, message);
        }

        public int status() {
            return getErrorCode().getCode() % 1000;
        }
    }

    private static final DefaultRedisScript<Long> RATE_LIMIT = new DefaultRedisScript<>("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('EXPIRE', KEYS[1], 60) end
            return n
            """, Long.class);
    private static final DefaultRedisScript<String> CONSUME = new DefaultRedisScript<>("""
            local value = redis.call('GET', KEYS[1])
            if not value then return nil end
            local claim = cjson.decode(value)
            if claim.reportId ~= ARGV[1] or claim.origin ~= ARGV[2] or claim.purpose ~= 'API_DEBUG_RESULT' then return nil end
            redis.call('DEL', KEYS[1])
            return value
            """, String.class);

    public Ticket issue(String reportId, String userId, String projectId, String sessionId, String origin) {
        requireIdentity(reportId, userId, projectId, sessionId);
        String acceptedOrigin = requireOrigin(origin);
        Claims claims = new Claims(userId, projectId, reportId, sessionId, acceptedOrigin, PURPOSE);
        validateSession(claims);
        try {
            Long count = redis.execute(RATE_LIMIT,
                    List.of(namespace + ":api-debug-ws:rate:" + DigestUtils.sha256Hex(userId)));
            if (count == null) {
                throw unavailable();
            }
            if (count > 30) {
                throw new TicketException(MsHttpResultCode.TOO_MANY_REQUESTS,
                        "调试连接申请过于频繁，请稍后重试");
            }

            String serializedClaims = JSON.toJSONString(claims);
            Boolean reserved = redis.opsForValue().setIfAbsent(ownerKey(reportId), serializedClaims,
                    Duration.ofSeconds(CHANNEL_TTL_SECONDS));
            if (Boolean.FALSE.equals(reserved)) {
                Claims existing = parseClaims(redis.opsForValue().get(ownerKey(reportId)));
                if (!sameOwner(existing, claims)) {
                    throw denied();
                }
            } else if (!Boolean.TRUE.equals(reserved)) {
                throw unavailable();
            }

            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(ticketKey(ticket), serializedClaims,
                    Duration.ofSeconds(TICKET_TTL_SECONDS)))) {
                throw unavailable();
            }
            return new Ticket(ticket, reportId, TICKET_TTL_SECONDS, PROTOCOL);
        } catch (TicketException exception) {
            throw exception;
        } catch (RuntimeException storeFailure) {
            throw storeUnavailable("ISSUE", storeFailure);
        }
    }

    public Claims consume(String ticket, String reportId, String origin) {
        if (ticket == null || !ticket.matches("[A-Za-z0-9_-]{43}") || !validReportId(reportId)) {
            throw denied();
        }
        String acceptedOrigin = requireOrigin(origin);
        String value;
        try {
            value = redis.execute(CONSUME, List.of(ticketKey(ticket)), reportId, acceptedOrigin);
        } catch (RuntimeException storeFailure) {
            throw storeUnavailable("CONSUME", storeFailure);
        }
        Claims claims = parseClaims(value);
        if (claims == null || !PURPOSE.equals(claims.purpose()) || !reportId.equals(claims.reportId())
                || !acceptedOrigin.equals(claims.origin())) {
            throw denied();
        }
        validateSession(claims);
        requireStoredOwner(claims);
        return claims;
    }

    /** Server-side executions may publish only to the channel reserved by this authenticated session. */
    public void requireExecutionOwner(String reportId, String userId, String projectId, String sessionId) {
        requireIdentity(reportId, userId, projectId, sessionId);
        Claims expected;
        try {
            expected = parseClaims(redis.opsForValue().get(ownerKey(reportId)));
        } catch (RuntimeException storeFailure) {
            throw storeUnavailable("EXECUTION_OWNER", storeFailure);
        }
        Claims actual = new Claims(userId, projectId, reportId, sessionId,
                expected == null ? null : expected.origin(), PURPOSE);
        if (!sameOwner(expected, actual)) {
            throw denied();
        }
        validateSession(expected);
    }

    private void requireStoredOwner(Claims claims) {
        Claims owner;
        try {
            owner = parseClaims(redis.opsForValue().get(ownerKey(claims.reportId())));
        } catch (RuntimeException storeFailure) {
            throw storeUnavailable("CHANNEL_OWNER", storeFailure);
        }
        if (!sameOwner(owner, claims)) {
            throw denied();
        }
    }

    private void validateSession(Claims claims) {
        if (claims == null || claims.sessionId() == null || claims.sessionId().isBlank()) {
            throw denied();
        }
        Session session;
        try {
            session = sessions.findById(claims.sessionId());
        } catch (RuntimeException storeFailure) {
            throw storeUnavailable("SESSION", storeFailure);
        }
        if (session == null || session.isExpired()) {
            throw denied();
        }
        Object user = session.getAttribute(SessionConstants.ATTR_USER);
        Object expiry = session.getAttribute(SessionLifetime.EXPIRES_AT);
        long absoluteExpiry = expiry instanceof Number value ? value.longValue()
                : session.getCreationTime().toEpochMilli() + SessionLifetime.MAX_AGE_MS;
        if (!(user instanceof SessionUser owner) || !Objects.equals(owner.getId(), claims.userId())
                || System.currentTimeMillis() >= absoluteExpiry) {
            throw denied();
        }
    }

    private void requireIdentity(String reportId, String userId, String projectId, String sessionId) {
        if (!validReportId(reportId) || userId == null || userId.isBlank() || projectId == null || projectId.isBlank()
                || sessionId == null || sessionId.isBlank()) {
            throw denied();
        }
    }

    private boolean validReportId(String reportId) {
        return reportId != null && reportId.matches(REPORT_ID_PATTERN);
    }

    private boolean sameOwner(Claims first, Claims second) {
        return first != null && second != null && PURPOSE.equals(first.purpose())
                && Objects.equals(first.userId(), second.userId())
                && Objects.equals(first.projectId(), second.projectId())
                && Objects.equals(first.reportId(), second.reportId())
                && Objects.equals(first.sessionId(), second.sessionId());
    }

    private Claims parseClaims(String value) {
        if (value == null) {
            return null;
        }
        try {
            return JSON.parseObject(value, Claims.class);
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private String requireOrigin(String origin) {
        try {
            if (origin == null || origin.length() > 200) {
                throw new IllegalArgumentException("Invalid origin");
            }
            URI uri = URI.create(origin);
            if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getPort() == 0 || uri.getPort() > 65535
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                    || (uri.getPath() != null && !uri.getPath().isEmpty() && !"/".equals(uri.getPath()))) {
                throw new IllegalArgumentException("Invalid origin");
            }
            return uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getRawAuthority().toLowerCase(Locale.ROOT);
        } catch (RuntimeException invalid) {
            throw denied();
        }
    }

    private String ownerKey(String reportId) {
        return namespace + ":api-debug-ws:owner:" + DigestUtils.sha256Hex(reportId);
    }

    private String ticketKey(String ticket) {
        return namespace + ":api-debug-ws:ticket:" + DigestUtils.sha256Hex(ticket);
    }

    private TicketException storeUnavailable(String stage, RuntimeException failure) {
        LogUtils.error("API 调试结果通道依赖异常，阶段={}，原因类型={}", stage, failure.getClass().getSimpleName());
        return unavailable();
    }

    public static TicketException denied() {
        return new TicketException(MsHttpResultCode.FORBIDDEN, "调试结果连接验证失败，请重新执行调试");
    }

    public static TicketException unavailable() {
        return new TicketException(MsHttpResultCode.SERVICE_UNAVAILABLE, "调试结果连接暂不可用，请稍后重试");
    }
}
