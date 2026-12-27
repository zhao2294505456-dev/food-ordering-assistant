package com.project.platform.infrastructure.cloudbase;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpHeaders;
import java.net.URI;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;

import static org.junit.jupiter.api.Assertions.*;

class CloudbasePostgresHttpClientTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KEY = "test-server-key-never-a-real-credential";

    @Test
    void sendsBoundValuesWithoutInterpolatingThemIntoSql() throws Exception {
        RecordingClient transport = new RecordingClient(200, "[{\"id\":7,\"amount\":18.25}]");
        var client = client(transport);
        String input = "x' OR 1=1 --";
        var rows = client.executeSql("SELECT id, amount FROM example WHERE name=$1", List.of(input));
        assertEquals(7, rows.get(0).get("id"));
        assertEquals(new java.math.BigDecimal("18.25"), rows.get(0).get("amount"));
        HttpRequest request = transport.onlyRequest();
        var body = JSON.readTree(body(request));
        assertEquals("SELECT id, amount FROM example WHERE name=$1", body.path("sql").asText());
        assertEquals(input, body.path("parameters").get(0).asText());
        assertEquals("https", request.uri().getScheme());
        assertEquals("demo-env.api.tcloudbasegateway.com", request.uri().getHost());
        assertEquals("/v1/rdb/exec-pgsql", request.uri().getPath());
        assertEquals("Bearer " + KEY, request.headers().firstValue("Authorization").orElseThrow());
        assertFalse(body.toString().contains(KEY));
    }

    @Test
    void atomicBusinessCommandUsesOneRpcAndKeepsArgumentStructure() throws Exception {
        RecordingClient transport = new RecordingClient(200, "{\"version\":2,\"status\":\"SETTLED\"}");
        var result = client(transport).callFunction("campus_bill_receipt",
                Map.of("p_actor", 12, "p_input", Map.of("groupId", "example", "version", 1)));
        assertEquals(2, result.path("version").asInt());
        HttpRequest request = transport.onlyRequest();
        assertEquals("/v1/rdb/rest/rpc/campus_bill_receipt", request.uri().getPath());
        assertEquals(12, JSON.readTree(body(request)).path("p_actor").asInt());
        assertEquals(1, transport.requests.size());
    }

    @Test
    void errorsDoNotExposeCredentialSqlOrPrivateMaterial() throws Exception {
        RecordingClient transport = new RecordingClient(403, "{\"code\":\"ACTION_FORBIDDEN\",\"message\":\""
                + KEY + " private-image-and-sql\"}");
        var error = assertThrows(CloudbasePostgresHttpClient.DatabaseAccessException.class,
                () -> client(transport).executeSql("SELECT 1", List.of()));
        assertEquals("ACTION_FORBIDDEN", error.code());
        assertEquals(403, error.status());
        assertNotNull(error.requestId());
        assertFalse(error.toString().contains(KEY));
        assertFalse(error.toString().contains("private-image"));
        assertNull(error.getCause());
    }

    @Test
    void rejectsTransactionFragmentsAndPathInjectionBeforeNetworkAccess() {
        RecordingClient transport = new RecordingClient(200, "[]");
        var client = client(transport);
        assertThrows(IllegalArgumentException.class, () -> client.executeSql("BEGIN", List.of()));
        assertThrows(IllegalArgumentException.class, () -> client.executeSql("SELECT 1; COMMIT", List.of()));
        assertThrows(IllegalArgumentException.class, () -> client.callFunction("../other", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> client.executeSql("SELECT $1", List.of(Double.NaN)));
        assertTrue(transport.requests.isEmpty());
    }

    private CloudbasePostgresHttpClient client(HttpClient transport) {
        return new CloudbasePostgresHttpClient("demo-env", KEY, JSON, transport);
    }

    static String body(HttpRequest request) throws Exception {
        var bytes = new java.io.ByteArrayOutputStream();
        var done = new CompletableFuture<String>();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer buffer) {
                byte[] part = new byte[buffer.remaining()]; buffer.get(part); bytes.writeBytes(part);
            }
            public void onError(Throwable error) { done.completeExceptionally(error); }
            public void onComplete() { done.complete(bytes.toString(StandardCharsets.UTF_8)); }
        });
        return done.get(2, java.util.concurrent.TimeUnit.SECONDS);
    }

    /** 记录真实构造的 JDK 请求；不需要 agent、自附加进程或对外网络。 */
    static final class RecordingClient extends HttpClient {
        private final int status;
        private final String response;
        final List<HttpRequest> requests = new ArrayList<>();
        RecordingClient(int status, String response) { this.status = status; this.response = response; }
        HttpRequest onlyRequest() { assertEquals(1, requests.size()); return requests.get(0); }
        public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
        public Optional<Duration> connectTimeout() { return Optional.of(Duration.ofSeconds(15)); }
        public Redirect followRedirects() { return Redirect.NEVER; }
        public Optional<ProxySelector> proxy() { return Optional.empty(); }
        public SSLContext sslContext() { throw new UnsupportedOperationException(); }
        public SSLParameters sslParameters() { return new SSLParameters(); }
        public Optional<Authenticator> authenticator() { return Optional.empty(); }
        public Version version() { return Version.HTTP_1_1; }
        public Optional<Executor> executor() { return Optional.empty(); }
        @SuppressWarnings("unchecked")
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
            requests.add(request);
            return (HttpResponse<T>) new StringResponse(status, response, request);
        }
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
            throw new UnsupportedOperationException();
        }
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                HttpResponse.BodyHandler<T> handler, HttpResponse.PushPromiseHandler<T> push) {
            throw new UnsupportedOperationException();
        }
    }

    private record StringResponse(int statusCode, String body, HttpRequest request) implements HttpResponse<String> {
        public Optional<HttpResponse<String>> previousResponse() { return Optional.empty(); }
        public HttpHeaders headers() { return HttpHeaders.of(Map.of(), (name, value) -> true); }
        public Optional<SSLSession> sslSession() { return Optional.empty(); }
        public URI uri() { return request.uri(); }
        public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
    }
}
