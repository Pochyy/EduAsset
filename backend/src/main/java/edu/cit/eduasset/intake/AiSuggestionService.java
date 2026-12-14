package edu.cit.eduasset.intake;

import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.ItemCategory;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import edu.cit.eduasset.demand.policy.PolicyService;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * SDD {@code POST /intake/suggest} (FR-4.02 to FR-4.04, FR-4.09, FR-4.10, NFR-P3, NFR-R1).
 *
 * <p>Order of checks: the photo (JPEG or PNG, at most 5 MB, SDD section 6.3), then the monthly cap
 * (SRS v1.0 FR-4.09), then the AI. A request that reaches the AI is counted, whether or not it
 * succeeds, because the provider may bill it either way: one {@code AI_SUGGESTION_REQUESTED} audit
 * entry each, and this month's spend is that count times {@code eduasset.ai.cost-per-request-php}.
 *
 * <p>Every failure the user can do nothing about is {@code 503}: {@code AI_CAP_REACHED} or
 * {@code AI_UNAVAILABLE}. The screen answers both by opening manual registration, which works
 * without the AI (FR-4.09, NFR-R1).
 *
 * <p>Deliberately not {@code @Transactional}: each audit entry commits on its own, so a failed
 * call is still counted and logged even though the request ends in an error.
 */
@Service
public class AiSuggestionService {

    static final long MAX_PHOTO_BYTES = 5L * 1024 * 1024;
    static final Set<String> PHOTO_TYPES = Set.of("image/jpeg", "image/png");
    static final List<String> CATEGORIES = Arrays.stream(ItemCategory.values()).map(Enum::name).toList();
    static final String REQUESTED = "AI_SUGGESTION_REQUESTED";

    /** The suggestion as the screen gets it: no quantity, serial or newness (FR-4.04, FR-4.10). */
    public record Suggestion(String suggestedName, String suggestedCategory, String model) {
    }

    private final VisionAiClient ai;
    private final AiProperties properties;
    private final PolicyService policy;
    private final AuditLogService audit;
    private final JdbcTemplate jdbc;
    private final AppClock clock;

    AiSuggestionService(VisionAiClient ai, AiProperties properties, PolicyService policy,
                        AuditLogService audit, JdbcTemplate jdbc, AppClock clock) {
        this.ai = ai;
        this.properties = properties;
        this.policy = policy;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Suggestion suggest(MultipartFile photo, CurrentUser actor) {
        byte[] bytes = readPhoto(photo);
        String mimeType = photo.getContentType().toLowerCase(Locale.ROOT);

        BigDecimal cap = policy.current().aiMonthlyCap();
        BigDecimal spent = spendThisMonth();
        if (cap != null && spent.compareTo(cap) >= 0) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.AI_CAP_REACHED,
                    "This month's AI usage cap (₱%s) has been reached. Register the item manually."
                            .formatted(cap.toPlainString()));
        }

        audit.record(actor, REQUESTED, "INTAKE", "suggest",
                "Photo sent to %s (%s, %d KB)".formatted(properties.model(), mimeType, bytes.length / 1024));
        VisionAiClient.AiSuggestion answer;
        try {
            answer = ai.suggest(bytes, mimeType, CATEGORIES);
        } catch (VisionAiClient.AiUnavailableException ex) {
            audit.record(actor, "AI_SUGGESTION_FAILED", "INTAKE", "suggest", ex.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.AI_UNAVAILABLE,
                    "AI suggestion unavailable: " + ex.getMessage() + " Register the item manually.");
        }
        return new Suggestion(answer.name(), answer.category(), properties.model());
    }

    /** Pesos spent on AI this calendar month (campus time zone). */
    public BigDecimal spendThisMonth() {
        OffsetDateTime monthStart = clock.today().withDayOfMonth(1).atStartOfDay(clock.zone()).toOffsetDateTime();
        Integer requests = jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE action = ? AND at >= ?", Integer.class, REQUESTED, monthStart);
        BigDecimal each = properties.costPerRequestPhp() == null ? BigDecimal.ZERO : properties.costPerRequestPhp();
        return each.multiply(BigDecimal.valueOf(requests == null ? 0 : requests));
    }

    private static byte[] readPhoto(MultipartFile photo) {
        if (photo == null || photo.isEmpty()) {
            throw field("Attach a photo of one item type.");
        }
        String type = photo.getContentType() == null ? "" : photo.getContentType().toLowerCase(Locale.ROOT);
        if (!PHOTO_TYPES.contains(type)) {
            throw field("Must be a JPEG or PNG image.");
        }
        if (photo.getSize() > MAX_PHOTO_BYTES) {
            throw field("Must be at most 5 MB.");
        }
        try {
            return photo.getBytes();
        } catch (IOException ex) {
            throw field("The photo could not be read.");
        }
    }

    private static ApiException field(String message) {
        return ApiException.validation("Request validation failed.", List.of(new ApiError.FieldError("photo", message)));
    }
}
