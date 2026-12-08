package io.metersphere.api.parser.api.dataimport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwaggerUrlFetcherTests {

    @ParameterizedTest
    @ValueSource(strings = {
            "file:///etc/passwd",
            "ftp://example.com/openapi.json",
            "http://user:password@example.com/openapi.json",
            "https://example.com:8443/openapi.json",
            "http://example.com:443/openapi.json",
            "https://example.com:80/openapi.json",
            "https://example.com/openapi.json#fragment",
            "not-a-url"
    })
    void unsafeUrlFormsAreRejected(String value) {
        assertThrows(SwaggerUrlFetcher.FetchException.class, () -> SwaggerUrlFetcher.validateUri(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://example.com/openapi.json?version=3&format=yaml",
            "http://example.com:80/openapi.json",
            "https://example.com/openapi.json?version=3&format=yaml",
            "https://example.com:443/openapi.json"
    })
    void defaultPublicUrlFormsArePreserved(String value) {
        assertEquals(value, SwaggerUrlFetcher.validateUri(value).toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0.0.0.0", "127.0.0.1", "10.0.0.1", "100.64.0.1", "169.254.169.254",
            "172.16.0.1", "192.0.2.1", "192.168.1.1", "198.18.0.1", "198.51.100.1",
            "203.0.113.1", "224.0.0.1", "255.255.255.255", "::1", "fc00::1", "fe80::1",
            "2001:db8::1", "2002:7f00::1", "3fff::1", "::ffff:127.0.0.1"
    })
    void nonPublicAddressesAreRejected(String value) throws Exception {
        assertThrows(SwaggerUrlFetcher.FetchException.class,
                () -> SwaggerUrlFetcher.requirePublic(InetAddress.getByName(value)));
    }

    @Test
    void publicAddressesRemainAllowed() throws Exception {
        SwaggerUrlFetcher.requirePublic(InetAddress.getByName("8.8.8.8"));
        SwaggerUrlFetcher.requirePublic(InetAddress.getByName("2606:4700:4700::1111"));
    }

    @Test
    void approvedDnsAnswersArePinned() throws Exception {
        InetAddress[] approved = {InetAddress.getByName("8.8.8.8")};
        var resolver = SwaggerUrlFetcher.pinnedResolver("api.example.com", approved);

        assertArrayEquals(approved, resolver.resolve("api.example.com"));
        assertThrows(UnknownHostException.class, () -> resolver.resolve("internal.example.com"));
    }

    @Test
    void crossOriginRedirectDropsHeaders() {
        URI initial = URI.create("https://api.example.com/openapi.json");

        assertTrue(SwaggerUrlFetcher.sameOrigin(initial, URI.create("https://api.example.com/v2/openapi.json")));
        assertFalse(SwaggerUrlFetcher.sameOrigin(initial, URI.create("https://cdn.example.com/openapi.json")));
        assertFalse(SwaggerUrlFetcher.sameOrigin(initial, URI.create("http://api.example.com/openapi.json")));
    }

    @Test
    void responseBodyLimitIsEnforced() {
        byte[] oversized = new byte[SwaggerUrlFetcher.MAX_RESPONSE_BYTES + 1];
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

        assertThrows(SwaggerUrlFetcher.FetchException.class,
                () -> SwaggerUrlFetcher.readBounded(new ByteArrayInputStream(oversized), deadline));
    }

    @Test
    void ordinaryResponseBodyIsPreserved() throws Exception {
        byte[] document = "openapi: 3.0.1".getBytes(StandardCharsets.UTF_8);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

        assertArrayEquals(document,
                SwaggerUrlFetcher.readBounded(new ByteArrayInputStream(document), deadline));
    }
}
