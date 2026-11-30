package edu.cit.eduasset.units;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.config.EduAssetProperties;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.client.RestClient;

/**
 * {@link SupabaseStorageService} against a local HTTP server standing in for Supabase Storage, so
 * the request paths, headers and response handling are checked without a network.
 */
class SupabaseStorageServiceTest {

    private static final String NEW_KEY = "sb_secret_test-key-value";
    private static final String JWT_KEY = "eyJhbGciOiJIUzI1NiJ9.service.role";

    record Seen(String method, String path, Map<String, List<String>> headers, String body) {
    }

    private HttpServer server;
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String responseBody = "{}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    Map.copyOf(exchange.getRequestHeaders()), body));
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private SupabaseStorageService service(String key) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        EduAssetProperties props = new EduAssetProperties("Asia/Manila", null,
                new EduAssetProperties.Supabase(url, key, "eduasset-files", 300), null, null);
        return new SupabaseStorageService(props, RestClient.builder());
    }

    private static MockMultipartFile jpeg(String name) {
        return new MockMultipartFile("photo", name, "image/jpeg", new byte[] {1, 2, 3});
    }

    private static String header(Seen request, String name) {
        return request.headers().entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase(name))
                .map(e -> e.getValue().get(0))
                .findFirst().orElse(null);
    }

    @Test
    @DisplayName("upload posts the bytes to the private bucket and returns the object path, not a URL")
    void uploadReturnsObjectPath() {
        String path = service(NEW_KEY).upload(jpeg("../../etc/jam photo.JPG"), "incidents", "../../etc/jam photo.JPG");

        assertThat(path).matches("incidents/[0-9a-f-]{36}-jam-photo\\.jpg");
        Seen request = seen.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/storage/v1/object/eduasset-files/" + path);
        assertThat(header(request, "Content-Type")).isEqualTo("image/jpeg");
        assertThat(header(request, "x-upsert")).isEqualTo("false");
        assertThat(header(request, "apikey")).isEqualTo(NEW_KEY);
    }

    @Test
    @DisplayName("a new-style sb_secret key goes only in apikey; a legacy JWT key also goes in Authorization")
    void keyHeaders() {
        service(NEW_KEY).upload(jpeg("a.jpg"), "incidents", "a.jpg");
        service(JWT_KEY).upload(jpeg("b.jpg"), "incidents", "b.jpg");

        assertThat(header(seen.get(0), "Authorization")).isNull();
        assertThat(header(seen.get(1), "apikey")).isEqualTo(JWT_KEY);
        assertThat(header(seen.get(1), "Authorization")).isEqualTo("Bearer " + JWT_KEY);
    }

    @Test
    @DisplayName("signedUrl asks for the configured TTL and returns an absolute URL under /storage/v1")
    void signedUrl() {
        responseBody = "{\"signedURL\":\"/object/sign/eduasset-files/incidents/x.jpg?token=abc\"}";

        String url = service(NEW_KEY).signedUrl("incidents/x.jpg");

        int port = server.getAddress().getPort();
        assertThat(url).isEqualTo("http://127.0.0.1:" + port
                + "/storage/v1/object/sign/eduasset-files/incidents/x.jpg?token=abc");
        Seen request = seen.get(0);
        assertThat(request.path()).isEqualTo("/storage/v1/object/sign/eduasset-files/incidents/x.jpg");
        assertThat(request.body()).contains("\"expiresIn\":300");
    }

    @Test
    @DisplayName("a Supabase failure is a 503 STORAGE_UNAVAILABLE that carries neither the key nor Supabase's body")
    void failureIs503WithoutLeaks() {
        status = 403;
        responseBody = "{\"message\":\"invalid key " + NEW_KEY + "\"}";

        assertThatThrownBy(() -> service(NEW_KEY).upload(jpeg("a.jpg"), "incidents", "a.jpg"))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.code()).isEqualTo(ErrorCode.STORAGE_UNAVAILABLE);
                    assertThat(ex.getMessage()).doesNotContain(NEW_KEY).doesNotContain("invalid key");
                });
        assertThatThrownBy(() -> service(NEW_KEY).signedUrl("incidents/a.jpg"))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.STORAGE_UNAVAILABLE));
    }

    @Test
    @DisplayName("an unreachable Supabase is also 503")
    void unreachableIs503() {
        SupabaseStorageService service = service(NEW_KEY);
        server.stop(0);

        assertThatThrownBy(() -> service.upload(jpeg("a.jpg"), "incidents", "a.jpg"))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.STORAGE_UNAVAILABLE));
    }

    @Test
    @DisplayName("non-images and empty files are 400 on field file, and nothing is sent")
    void rejectsBadFiles() {
        SupabaseStorageService service = service(NEW_KEY);

        assertThatThrownBy(() -> service.upload(
                new MockMultipartFile("photo", "x.pdf", "application/pdf", new byte[] {1}), "incidents", "x.pdf"))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(ex.fieldErrors()).extracting(f -> f.field()).containsExactly("file");
                });
        assertThatThrownBy(() -> service.upload(
                new MockMultipartFile("photo", "x.jpg", "image/jpeg", new byte[0]), "incidents", "x.jpg"))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThat(seen).isEmpty();
    }

    @Test
    @DisplayName("folder and storage path must not escape the bucket")
    void rejectsTraversal() {
        SupabaseStorageService service = service(NEW_KEY);

        assertThatThrownBy(() -> service.upload(jpeg("a.jpg"), "../secrets", "a.jpg"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.signedUrl("../other-bucket/x.jpg"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.signedUrl("/incidents/x.jpg"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(seen).isEmpty();
    }

    @Test
    @DisplayName("safeStem keeps a short readable name and drops directories and the extension")
    void safeStem() {
        assertThat(SupabaseStorageService.safeStem("C:\\photos\\Jam #2 (front).png")).isEqualTo("Jam-2-front");
        assertThat(SupabaseStorageService.safeStem(null)).isEqualTo("file");
        assertThat(SupabaseStorageService.safeStem("...")).isEqualTo("file");
        assertThat(SupabaseStorageService.safeStem("a".repeat(100) + ".jpg")).hasSize(60);
    }

    @Test
    @DisplayName("the properties' toString never prints the key")
    void propertiesHideKey() {
        assertThat(new EduAssetProperties.Supabase("u", NEW_KEY, "b", 300).toString()).doesNotContain(NEW_KEY);
    }
}
