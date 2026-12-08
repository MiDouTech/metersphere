package io.metersphere.system.sso.miduo;

import io.metersphere.system.config.MiduoSsoProperties;
import jakarta.annotation.Resource;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * state 生成与一次性消费（防 CSRF）。
 */
@Service
public class MiduoSsoStateService {

    private static final String KEY_PREFIX = "miduo:sso:state:";
    private static final String BROWSER_COOKIE = "__Host-miduo-sso-launch";
    private static final Pattern RANDOM_VALUE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private MiduoSsoProperties properties;

    public String generateState(HttpServletRequest request, HttpServletResponse response) {
        String browserBinding = browserBinding(request);
        if (!RANDOM_VALUE.matcher(browserBinding).matches()) {
            browserBinding = randomValue();
        }
        String state = randomValue();
        long ttl = Math.max(60, properties.getStateTtlSeconds());
        stringRedisTemplate.opsForValue().set(KEY_PREFIX + state, browserBinding, Duration.ofSeconds(ttl));
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(BROWSER_COOKIE, browserBinding)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/")
                .maxAge(Duration.ofSeconds(ttl))
                .build().toString());
        return state;
    }

    private String randomValue() {
        byte[] buf = new byte[32];
        RANDOM.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    public void consumeState(String state, HttpServletRequest request) {
        if (StringUtils.isBlank(state) || !RANDOM_VALUE.matcher(state).matches()) {
            throw invalidState();
        }
        String expectedBinding = stringRedisTemplate.opsForValue().getAndDelete(KEY_PREFIX + state);
        String actualBinding = browserBinding(request);
        if (!RANDOM_VALUE.matcher(actualBinding).matches()
                || StringUtils.isBlank(expectedBinding)
                || !MessageDigest.isEqual(expectedBinding.getBytes(StandardCharsets.US_ASCII),
                actualBinding.getBytes(StandardCharsets.US_ASCII))) {
            throw invalidState();
        }
    }

    private String browserBinding(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return StringUtils.EMPTY;
        }
        for (Cookie cookie : cookies) {
            if (StringUtils.equals(BROWSER_COOKIE, cookie.getName())) {
                return StringUtils.defaultString(cookie.getValue());
            }
        }
        return StringUtils.EMPTY;
    }

    private MiduoSsoException invalidState() {
        return new MiduoSsoException("state 无效或已过期，请从登录页重新进入");
    }
}
