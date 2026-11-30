package edu.cit.eduasset.units;

import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.config.EduAssetProperties;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;

/**
 * {@link StorageService} over the Supabase Storage REST API, against the private bucket named by
 * {@code SUPABASE_BUCKET} (API-CONTRACT section 9: "store a URL/reference, not a blob").
 *
 * <p><b>What callers get back.</b> {@link #upload} returns the object path inside the bucket, e.g.
 * {@code incidents/3f2a...-jam.jpg}. Store that in your table. Never store a signed URL: it expires
 * after {@code eduasset.supabase.signed-url-ttl-seconds} (300 s by default). Call {@link #signedUrl}
 * each time a response needs to show the photo.
 *
 * <p><b>The key.</b> {@code SUPABASE_SECRET_KEY} is sent only to Supabase, only in request headers.
 * It never appears in a return value, an exception message or a log line. A failure from Supabase
 * becomes {@code 503 STORAGE_UNAVAILABLE} with a generic message; Supabase's own response body is
 * not passed on, because it can echo request details.
 *
 * <p><b>Two key formats.</b> A legacy {@code service_role} key is a JWT and goes in both
 * {@code apikey} and {@code Authorization: Bearer}. A new-style {@code sb_secret_...} key is not a
 * JWT. Supabase accepts it only in {@code apikey} and rejects it as a Bearer token, so the
 * Authorization header is sent only when the key looks like a JWT.
 *
 * <p><b>Accepted files.</b> Every caller uploads a photo (incident, replacement evidence, intake),
 * so only JPEG, PNG and WebP are accepted, up to Spring's multipart limit (10 MB). Anything else is
 * a {@code 400 VALIDATION_FAILED} on field {@code file}. Callers whose form field has another name
 * (e.g. {@code photo}) should check that it is present themselves, to return their own field error.
 */
@Service
class SupabaseStorageService implements StorageService {

    private static final Logger log = LoggerFactory.getLogger(SupabaseStorageService.class);

    private static final int DEFAULT_TTL_SECONDS = 300;

    private static final Map<String, String> EXTENSION_BY_TYPE = Map.of(
            MediaType.IMAGE_JPEG_VALUE, "jpg",
            MediaType.IMAGE_PNG_VALUE, "png",
            "image/webp", "webp");

    private static final Set<String> KNOWN_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp");

    /** A folder is one or more lowercase segments, e.g. {@code incidents} or {@code intake/IN-0012}. */
    private static final Pattern FOLDER = Pattern.compile("[a-z0-9][a-z0-9_-]*(/[A-Za-z0-9][A-Za-z0-9_-]*)*");

    /** An object path as {@link #upload} produces it; anything else is refused by {@link #signedUrl}. */
    private static final Pattern OBJECT_PATH = Pattern.compile("[A-Za-z0-9_/-]+(\\.[A-Za-z0-9]+)?");

    private final RestClient http;
    private final String baseUrl;
    private final String bucket;
    private final String secretKey;
    private final int ttlSeconds;

    SupabaseStorageService(EduAssetProperties properties, RestClient.Builder builder) {
        EduAssetProperties.Supabase supabase = properties.supabase();
        this.baseUrl = stripTrailingSlash(supabase.url());
        this.bucket = supabase.bucket();
        this.secretKey = supabase.secretKey();
        this.ttlSeconds = supabase.signedUrlTtlSeconds() > 0
                ? supabase.signedUrlTtlSeconds() : DEFAULT_TTL_SECONDS;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(30));
        this.http = builder.requestFactory(factory).build();
    }

    @Override
    public String upload(MultipartFile file, String folder, String filename) {
        if (file == null || file.isEmpty()) {
            throw fileError("A file is required.");
        }
        String contentType = file.getContentType() == null
                ? "" : file.getContentType().toLowerCase(Locale.ROOT);
        String extension = EXTENSION_BY_TYPE.get(contentType);
        if (extension == null) {
            throw fileError("Must be a JPEG, PNG or WebP image.");
        }
        if (folder == null || !FOLDER.matcher(folder).matches()) {
            throw new IllegalArgumentException("Invalid storage folder: " + folder);
        }

        String path = folder + "/" + UUID.randomUUID() + "-" + safeStem(filename) + "." + extension;
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw fileError("The file could not be read.");
        }

        try {
            http.post()
                    .uri(objectUri("/storage/v1/object/", path))
                    .headers(this::authHeaders)
                    .header("x-upsert", "false")
                    .contentType(MediaType.parseMediaType(contentType))
                    .body(bytes)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException ex) {
            throw unavailable("upload", path, ex);
        }
        return path;
    }

    @Override
    public String signedUrl(String storagePath) {
        if (storagePath == null || !OBJECT_PATH.matcher(storagePath).matches()
                || storagePath.contains("//") || storagePath.startsWith("/")) {
            throw new IllegalArgumentException("Invalid storage path.");
        }
        SignResponse signed;
        try {
            signed = http.post()
                    .uri(objectUri("/storage/v1/object/sign/", storagePath))
                    .headers(this::authHeaders)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("expiresIn", ttlSeconds))
                    .retrieve()
                    .body(SignResponse.class);
        } catch (RestClientException ex) {
            throw unavailable("sign", storagePath, ex);
        }
        if (signed == null || signed.signedURL() == null || signed.signedURL().isBlank()) {
            log.warn("Supabase Storage sign returned no URL for {}", storagePath);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.STORAGE_UNAVAILABLE,
                    "Photo storage is unavailable. Try again shortly.");
        }
        // Supabase returns a path relative to /storage/v1, e.g. /object/sign/bucket/path?token=...
        String relative = signed.signedURL().startsWith("/") ? signed.signedURL() : "/" + signed.signedURL();
        return baseUrl + "/storage/v1" + relative;
    }

    /** Supabase's sign response: {@code {"signedURL": "/object/sign/<bucket>/<path>?token=..."}}. */
    record SignResponse(String signedURL) {
    }

    private void authHeaders(HttpHeaders headers) {
        headers.set("apikey", secretKey);
        if (secretKey != null && secretKey.startsWith("eyJ")) {
            headers.setBearerAuth(secretKey);
        }
    }

    /** The path holds only characters {@link #FOLDER} and {@link #safeStem} allow, so no encoding is needed. */
    private URI objectUri(String prefix, String path) {
        return URI.create(baseUrl + prefix + bucket + "/" + path);
    }

    private ApiException unavailable(String operation, String path, RestClientException ex) {
        if (ex instanceof RestClientResponseException response) {
            log.warn("Supabase Storage {} failed for {}: HTTP {}", operation, path,
                    response.getStatusCode().value());
        } else {
            log.warn("Supabase Storage {} failed for {}: {}", operation, path,
                    ex.getClass().getSimpleName());
        }
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.STORAGE_UNAVAILABLE,
                "Photo storage is unavailable. Try again shortly.");
    }

    private static ApiException fileError(String message) {
        return ApiException.validation("Request validation failed.",
                List.of(new ApiError.FieldError("file", message)));
    }

    /**
     * Reduces a suggested filename to a short, safe stem: no directory parts, no extension (the
     * content type decides it), only letters, digits, dash and underscore.
     */
    static String safeStem(String filename) {
        String name = filename == null ? "" : filename;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        name = name.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        if (dot > 0 && KNOWN_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT))) {
            name = name.substring(0, dot);
        }
        name = name.replaceAll("[^A-Za-z0-9_-]+", "-").replaceAll("-{2,}", "-")
                .replaceAll("^-|-$", "");
        if (name.length() > 60) {
            name = name.substring(0, 60);
        }
        return name.isEmpty() ? "file" : name;
    }

    private static String stripTrailingSlash(String url) {
        if (url == null) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
