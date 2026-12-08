package io.metersphere.api.service;

import io.metersphere.sdk.constants.SessionConstants;
import io.metersphere.system.dto.sdk.SessionUser;
import io.metersphere.system.security.SessionLifetime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.redisson.spring.data.connection.RedissonConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.session.MapSession;
import org.springframework.session.MapSessionRepository;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@EnabledIfSystemProperty(named = "quality.redis", matches = "true")
class ApiDebugChannelTicketsTest {
    private static final String REPORT_ID = "0123456789abcdef0123456789abcdef";
    private static final String ORIGIN = "https://metersphere.example";
    private org.redisson.api.RedissonClient client;
    private StringRedisTemplate redis;
    private String namespace;
    private MapSessionRepository sessions;
    private MapSession session;

    @BeforeEach
    void prepare() {
        org.redisson.config.Config config = new org.redisson.config.Config();
        config.useSingleServer().setAddress("redis://127.0.0.1:16479");
        client = org.redisson.Redisson.create(config);
        redis = new StringRedisTemplate(new RedissonConnectionFactory(client));
        namespace = "api-debug-ws-test-" + UUID.randomUUID();
        sessions = new MapSessionRepository(new ConcurrentHashMap<>());
        session = sessions.createSession();
        io.metersphere.system.dto.user.UserDTO userDTO = new io.metersphere.system.dto.user.UserDTO();
        userDTO.setId("user");
        session.setAttribute(SessionConstants.ATTR_USER, SessionUser.fromUser(userDTO, session.getId()));
        session.setAttribute(SessionLifetime.EXPIRES_AT, System.currentTimeMillis() + 60000);
        sessions.save(session);
    }

    @AfterEach
    void cleanup() {
        if (redis != null) {
            Set<String> keys = redis.keys(namespace + ":*");
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
        if (client != null) {
            client.shutdown();
        }
    }

    @Test
    void ticketIsSingleUseAndBoundToReportOriginOwner() {
        ApiDebugChannelTickets first = service();
        ApiDebugChannelTickets second = service();
        ApiDebugChannelTickets.Ticket ticket = first.issue(REPORT_ID, "user", "project", session.getId(), ORIGIN);
        assertEquals(43, ticket.ticket().length());

        long accepted = IntStream.range(0, 20).parallel().filter(index -> {
            try {
                (index % 2 == 0 ? first : second).consume(ticket.ticket(), REPORT_ID, ORIGIN);
                return true;
            } catch (ApiDebugChannelTickets.TicketException denied) {
                assertEquals(403, denied.status());
                return false;
            }
        }).count();
        assertEquals(1, accepted);

        ApiDebugChannelTickets.Ticket wrongBoundary = first.issue(REPORT_ID, "user", "project", session.getId(), ORIGIN);
        assertThrows(ApiDebugChannelTickets.TicketException.class,
                () -> first.consume(wrongBoundary.ticket(), "fedcba9876543210fedcba9876543210", ORIGIN));
        assertThrows(ApiDebugChannelTickets.TicketException.class,
                () -> first.consume(wrongBoundary.ticket(), REPORT_ID, "https://evil.example"));
        assertThrows(ApiDebugChannelTickets.TicketException.class,
                () -> first.requireExecutionOwner(REPORT_ID, "other-user", "project", session.getId()));
        first.requireExecutionOwner(REPORT_ID, "user", "project", session.getId());
    }

    @Test
    void duplicateReservationAndExpiredSessionFailClosed() {
        ApiDebugChannelTickets tickets = service();
        tickets.issue(REPORT_ID, "user", "project", session.getId(), ORIGIN);
        assertThrows(ApiDebugChannelTickets.TicketException.class,
                () -> tickets.issue(REPORT_ID, "user", "other-project", session.getId(), ORIGIN));

        session.setAttribute(SessionLifetime.EXPIRES_AT, 1L);
        sessions.save(session);
        assertThrows(ApiDebugChannelTickets.TicketException.class,
                () -> tickets.requireExecutionOwner(REPORT_ID, "user", "project", session.getId()));
    }

    @Test
    void issuedCredentialAndReservationHaveBoundedLifetime() {
        ApiDebugChannelTickets tickets = service();
        tickets.issue(REPORT_ID, "user", "project", session.getId(), ORIGIN);
        Set<String> ticketKeys = redis.keys(namespace + ":api-debug-ws:ticket:*");
        Set<String> ownerKeys = redis.keys(namespace + ":api-debug-ws:owner:*");
        assertNotNull(ticketKeys);
        assertNotNull(ownerKeys);
        assertEquals(1, ticketKeys.size());
        assertEquals(1, ownerKeys.size());
        long ticketTtl = redis.getExpire(ticketKeys.iterator().next());
        long ownerTtl = redis.getExpire(ownerKeys.iterator().next());
        org.junit.jupiter.api.Assertions.assertTrue(ticketTtl > 0 && ticketTtl <= ApiDebugChannelTickets.TICKET_TTL_SECONDS);
        org.junit.jupiter.api.Assertions.assertTrue(ownerTtl > 0 && ownerTtl <= ApiDebugChannelTickets.CHANNEL_TTL_SECONDS);
    }

    private ApiDebugChannelTickets service() {
        ApiDebugChannelTickets service = new ApiDebugChannelTickets();
        ReflectionTestUtils.setField(service, "redis", redis);
        ReflectionTestUtils.setField(service, "sessions", sessions);
        ReflectionTestUtils.setField(service, "namespace", namespace);
        return service;
    }
}
