package io.metersphere.system.sso.miduo;

import io.metersphere.system.config.MiduoSsoProperties;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MiduoSsoStateServiceTest {

    private static final String STATE = "s".repeat(43);
    private static final String BROWSER_BINDING = "b".repeat(43);

    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private MiduoSsoStateService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        MiduoSsoProperties properties = new MiduoSsoProperties();
        properties.setStateTtlSeconds(600);
        service = new MiduoSsoStateService();
        ReflectionTestUtils.setField(service, "stringRedisTemplate", redis);
        ReflectionTestUtils.setField(service, "properties", properties);
    }

    @Test
    void generatedStateStoresBrowserBindingAndSetsProtectedCookie() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        String state = service.generateState(new MockHttpServletRequest(), response);

        ArgumentCaptor<String> binding = ArgumentCaptor.forClass(String.class);
        assertEquals(43, state.length());
        verify(values).set(eq("miduo:sso:state:" + state), binding.capture(), eq(Duration.ofSeconds(600)));
        String cookie = response.getHeader("Set-Cookie");
        assertTrue(cookie.startsWith("__Host-miduo-sso-launch=" + binding.getValue() + ";"));
        assertTrue(cookie.contains("Path=/"));
        assertTrue(cookie.contains("Secure"));
        assertTrue(cookie.contains("HttpOnly"));
        assertTrue(cookie.contains("SameSite=Lax"));
    }

    @Test
    void sameBrowserConsumesStateOnce() {
        when(values.getAndDelete("miduo:sso:state:" + STATE)).thenReturn(BROWSER_BINDING);
        MockHttpServletRequest request = requestWithBinding(BROWSER_BINDING);

        assertDoesNotThrow(() -> service.consumeState(STATE, request));

        verify(values).getAndDelete("miduo:sso:state:" + STATE);
    }

    @Test
    void blankOrMalformedStateIsRejectedBeforeRedis() {
        MockHttpServletRequest request = requestWithBinding(BROWSER_BINDING);

        assertThrows(MiduoSsoException.class, () -> service.consumeState(" ", request));
        assertThrows(MiduoSsoException.class, () -> service.consumeState("not-server-issued", request));

        verify(values, never()).getAndDelete(anyString());
    }

    @Test
    void expiredOrReplayedStateIsRejected() {
        when(values.getAndDelete("miduo:sso:state:" + STATE)).thenReturn(null);

        assertThrows(MiduoSsoException.class,
                () -> service.consumeState(STATE, requestWithBinding(BROWSER_BINDING)));
    }

    @Test
    void stateFromAnotherBrowserIsRejected() {
        when(values.getAndDelete("miduo:sso:state:" + STATE)).thenReturn("a".repeat(43));

        assertThrows(MiduoSsoException.class,
                () -> service.consumeState(STATE, requestWithBinding(BROWSER_BINDING)));
    }

    private MockHttpServletRequest requestWithBinding(String binding) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("__Host-miduo-sso-launch", binding));
        return request;
    }
}
