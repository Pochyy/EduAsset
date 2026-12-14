package edu.cit.eduasset.replacement;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes for verified replacement (FR-3.18 to FR-3.23). */
public final class ReplacementDtos {

    private ReplacementDtos() {
    }

    /** {@code POST /replacements}. */
    public record NewReplacementRequest(
            @NotBlank(message = "Required.") String oldAssetId,
            @NotBlank(message = "Required.")
            @Size(min = 5, max = 2000, message = "Must be 5 to 2000 characters.") String reason) {
    }

    /** {@code POST /replacements/{id}/scan-old}. */
    public record ScanOldRequest(@NotBlank(message = "Required.") String assetId) {
    }

    /** {@code POST /replacements/{id}/verify-new}. */
    public record VerifyNewRequest(@NotBlank(message = "Required.") String newAssetId) {
    }

    /** {@code POST /replacements/{id}/reject}. */
    public record RejectRequest(
            @NotBlank(message = "Required.")
            @Size(min = 5, max = 2000, message = "Must be 5 to 2000 characters.") String reason) {
    }

    /** One of the four rules (FR-3.21, FR-3.22): {@code OLD_RETIRED}, {@code NEW_UNUSED}, {@code DELIVERED_AFTER_REQUEST}, {@code DIFFERENT_ID}. */
    public record Rule(String code, boolean passed, String note) {
    }

    public record Verification(boolean valid, List<Rule> rules) {
    }

    /** A replacement as FR-3.18 records it. */
    public record ReplacementDto(
            String replacementId,
            String oldAssetId,
            String newAssetId,
            String reason,
            String requesterName,
            String status,
            OffsetDateTime requestedAt,
            OffsetDateTime oldVerifiedAt,
            String submittedBy,
            OffsetDateTime submittedAt,
            String secondApproverId,
            String secondApproverName,
            String verifiedBy,
            OffsetDateTime completedAt,
            String rejectedReason,
            List<String> photos) {
    }

    /** A replacement candidate (FR-3.19). */
    public record Candidate(String assetId, String itemId, String itemName, String deliveryRecordId,
                            LocalDate deliveredOn, String location) {
    }
}
