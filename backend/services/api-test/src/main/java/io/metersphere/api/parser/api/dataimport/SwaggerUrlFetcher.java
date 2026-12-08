package io.metersphere.api.parser.api.dataimport;

import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.LogUtils;
import io.metersphere.sdk.util.Translator;
import io.swagger.v3.parser.core.models.AuthorizationValue;
import org.apache.commons.lang3.StringUtils;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Fetches Swagger documents from public HTTP(S) targets without allowing DNS rebinding or redirect bypasses. */
final class SwaggerUrlFetcher {
    static final int MAX_RESPONSE_BYTES = 10 * 1024 * 1024;
    private static final int MAX_URL_LENGTH = 8192;
    private static final int MAX_REDIRECTS = 3;
    private static final int MAX_REQUEST_HEADERS = 64;
    private static final int MAX_HEADER_VALUE_LENGTH = 8192;
    private static final long TOTAL_TIMEOUT_MILLIS = 15_000;
    private static final long DNS_TIMEOUT_MILLIS = 3_000;
    private static final long CONNECT_TIMEOUT_MILLIS = 3_000;
    private static final long READ_TIMEOUT_MILLIS = 5_000;
    private static final Set<Integer> REDIRECT_STATUS = Set.of(301, 302, 303, 307, 308);
    private static final Set<String> TRANSPORT_HEADERS = Set.of(
            "host", "connection", "content-length", "transfer-encoding", "upgrade",
            "proxy-authorization", "proxy-connection", "te", "trailer", "accept-encoding");
    private static final ExecutorService DNS_EXECUTOR = new ThreadPoolExecutor(
            2, 2, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(16), runnable -> {
        Thread thread = new Thread(runnable, "swagger-import-dns");
        thread.setDaemon(true);
        return thread;
    }, new ThreadPoolExecutor.AbortPolicy());

    private SwaggerUrlFetcher() {
    }

    static String fetch(String value, List<AuthorizationValue> authorizationValues) {
        try {
            return fetchChecked(value, requestHeaders(authorizationValues));
        } catch (FetchException exception) {
            throw rejected(exception.category());
        } catch (SocketTimeoutException | TimeoutException exception) {
            throw rejected("TIMEOUT");
        } catch (UnknownHostException exception) {
            throw rejected("DNS_ERROR");
        } catch (Exception exception) {
            throw rejected("NETWORK_ERROR");
        }
    }

    private static String fetchChecked(String value, List<RequestHeader> headers) throws Exception {
        URI initial = validateUri(value);
        URI current = initial;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TOTAL_TIMEOUT_MILLIS);

        for (int redirectCount = 0; redirectCount <= MAX_REDIRECTS; redirectCount++) {
            InetAddress[] addresses = resolve(current.getHost(), deadline);
            for (InetAddress address : addresses) {
                requirePublic(address);
            }

            FetchResponse response = request(current, initial, headers, addresses, deadline);
            if (response.body() != null) {
                return response.body();
            }
            if (redirectCount == MAX_REDIRECTS) {
                throw new FetchException("REDIRECT_LIMIT");
            }
            try {
                current = validateUri(current.resolve(response.redirect()).toString());
            } catch (RuntimeException exception) {
                throw new FetchException("REDIRECT_INVALID");
            }
        }
        throw new FetchException("FETCH_FAILED");
    }

    private static FetchResponse request(URI uri, URI initial, List<RequestHeader> headers,
                                         InetAddress[] addresses, long deadline) throws Exception {
        DnsResolver pinnedResolver = pinnedResolver(uri.getHost(), addresses);
        long requestBudget = remaining(deadline);
        ConnectionConfig connectionConfig = ConnectionConfig.custom()
                .setConnectTimeout(Timeout.ofMilliseconds(Math.min(CONNECT_TIMEOUT_MILLIS, requestBudget)))
                .setSocketTimeout(Timeout.ofMilliseconds(Math.min(READ_TIMEOUT_MILLIS, requestBudget)))
                .build();

        try (var manager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(pinnedResolver)
                .setDefaultConnectionConfig(connectionConfig)
                .build();
             var client = HttpClients.custom()
                     .setConnectionManager(manager)
                     .disableRedirectHandling()
                     .disableAutomaticRetries()
                     .disableContentCompression()
                     .disableCookieManagement()
                     .build()) {
            HttpGet request = new HttpGet(uri);
            request.setHeader("Accept", "application/json, application/yaml, text/yaml, */*");
            request.setHeader("Accept-Encoding", "identity");
            if (sameOrigin(initial, uri)) {
                headers.forEach(header -> request.addHeader(header.name(), header.value()));
            }
            request.setConfig(RequestConfig.custom()
                    .setConnectionRequestTimeout(Timeout.ofMilliseconds(Math.min(1_000, remaining(deadline))))
                    .setResponseTimeout(Timeout.ofMilliseconds(Math.min(READ_TIMEOUT_MILLIS, remaining(deadline))))
                    .build());

            return client.execute(request, response -> {
                int status = response.getCode();
                if (REDIRECT_STATUS.contains(status)) {
                    var location = response.getFirstHeader("Location");
                    if (location == null || StringUtils.isBlank(location.getValue())) {
                        throw new FetchException("REDIRECT_INVALID");
                    }
                    return new FetchResponse(null, location.getValue());
                }
                if (status < 200 || status > 299 || response.getEntity() == null) {
                    throw new FetchException("HTTP_STATUS");
                }
                var encoding = response.getFirstHeader("Content-Encoding");
                if (encoding != null && !"identity".equalsIgnoreCase(encoding.getValue())) {
                    throw new FetchException("CONTENT_ENCODING");
                }
                long contentLength = response.getEntity().getContentLength();
                if (contentLength > MAX_RESPONSE_BYTES) {
                    throw new FetchException("RESPONSE_TOO_LARGE");
                }
                byte[] bytes = readBounded(response.getEntity().getContent(), deadline);
                return new FetchResponse(new String(bytes, StandardCharsets.UTF_8), null);
            });
        }
    }

    static URI validateUri(String value) {
        if (value == null || value.length() > MAX_URL_LENGTH
                || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new FetchException("URL_INVALID");
        }
        try {
            URI uri = new URI(value.strip());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            boolean defaultPort = port == -1 || "http".equals(scheme) && port == 80
                    || "https".equals(scheme) && port == 443;
            if (!("http".equals(scheme) || "https".equals(scheme)) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getRawFragment() != null || !defaultPort) {
                throw new FetchException("URL_INVALID");
            }
            return uri;
        } catch (FetchException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new FetchException("URL_INVALID");
        }
    }

    static void requirePublic(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            throw new FetchException("TARGET_FORBIDDEN");
        }
        int first = bytes[0] & 255;
        int second = bytes[1] & 255;
        if (bytes.length == 4) {
            int third = bytes[2] & 255;
            if (first == 0 || first == 10 || first == 127 || first >= 224
                    || first == 100 && second >= 64 && second <= 127
                    || first == 169 && second == 254
                    || first == 172 && second >= 16 && second <= 31
                    || first == 192 && (second == 0 || second == 168)
                    || first == 192 && second == 88 && third == 99
                    || first == 192 && second == 2
                    || first == 198 && (second == 18 || second == 19 || second == 51)
                    || first == 203 && second == 0 && third == 113) {
                throw new FetchException("TARGET_FORBIDDEN");
            }
            return;
        }
        if (bytes.length != 16 || first < 0x20 || first > 0x3f
                || first == 0x3f && second == 0xff
                || first == 0x20 && second == 0x02
                || first == 0x20 && second == 0x01 && (bytes[2] & 255) < 2
                || first == 0x20 && second == 0x01 && (bytes[2] & 255) == 0x0d && (bytes[3] & 255) == 0xb8) {
            throw new FetchException("TARGET_FORBIDDEN");
        }
    }

    static DnsResolver pinnedResolver(String host, InetAddress[] addresses) {
        InetAddress[] approved = addresses.clone();
        return new DnsResolver() {
            @Override
            public InetAddress[] resolve(String target) throws UnknownHostException {
                if (!host.equalsIgnoreCase(target)) {
                    throw new UnknownHostException("Unapproved host");
                }
                return approved.clone();
            }

            @Override
            public String resolveCanonicalHostname(String target) throws UnknownHostException {
                resolve(target);
                return host;
            }
        };
    }

    static boolean sameOrigin(URI first, URI second) {
        return first.getScheme().equalsIgnoreCase(second.getScheme())
                && first.getHost().equalsIgnoreCase(second.getHost())
                && effectivePort(first) == effectivePort(second);
    }

    static byte[] readBounded(InputStream input, long deadline) throws IOException {
        try (input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                remaining(deadline);
                if (count > MAX_RESPONSE_BYTES - output.size()) {
                    throw new FetchException("RESPONSE_TOO_LARGE");
                }
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private static InetAddress[] resolve(String host, long deadline) throws Exception {
        Future<InetAddress[]> future;
        try {
            future = DNS_EXECUTOR.submit(() -> InetAddress.getAllByName(host));
        } catch (RejectedExecutionException exception) {
            throw new FetchException("DNS_BUSY");
        }
        try {
            InetAddress[] addresses = future.get(Math.min(DNS_TIMEOUT_MILLIS, remaining(deadline)), TimeUnit.MILLISECONDS);
            if (addresses.length == 0) {
                throw new FetchException("DNS_ERROR");
            }
            return addresses;
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof UnknownHostException unknownHostException) {
                throw unknownHostException;
            }
            throw exception;
        } finally {
            future.cancel(true);
        }
    }

    private static List<RequestHeader> requestHeaders(List<AuthorizationValue> authorizationValues) {
        if (authorizationValues == null) {
            return List.of();
        }
        if (authorizationValues.size() > MAX_REQUEST_HEADERS) {
            throw new FetchException("HEADERS_INVALID");
        }
        List<RequestHeader> headers = new ArrayList<>();
        for (AuthorizationValue authorizationValue : authorizationValues) {
            if (authorizationValue == null || !"header".equalsIgnoreCase(authorizationValue.getType())) {
                continue;
            }
            String name = authorizationValue.getKeyName();
            String value = authorizationValue.getValue();
            if (StringUtils.isBlank(name) || value == null || value.length() > MAX_HEADER_VALUE_LENGTH
                    || !name.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
                    || TRANSPORT_HEADERS.contains(name.toLowerCase(Locale.ROOT))
                    || value.codePoints().anyMatch(Character::isISOControl)) {
                throw new FetchException("HEADERS_INVALID");
            }
            headers.add(new RequestHeader(name, value));
        }
        return List.copyOf(headers);
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static long remaining(long deadline) throws SocketTimeoutException {
        long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        if (remaining <= 0 || Thread.currentThread().isInterrupted()) {
            throw new SocketTimeoutException();
        }
        return remaining;
    }

    private static MSException rejected(String category) {
        LogUtils.warn("swagger_url_import_failed stage=FETCH category={}", category);
        return new MSException(Translator.get("url_format_error"));
    }

    private record RequestHeader(String name, String value) {
    }

    private record FetchResponse(String body, String redirect) {
    }

    static final class FetchException extends RuntimeException {
        private final String category;

        private FetchException(String category) {
            super(category);
            this.category = category;
        }

        private String category() {
            return category;
        }
    }
}
