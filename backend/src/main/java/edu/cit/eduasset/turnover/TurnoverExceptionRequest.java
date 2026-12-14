package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.enums.TurnoverExceptionType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /turnovers/exceptions}: install into a slot that has nothing to return, because the
 * machine arrived without one ({@code FIRST_INSTALL}) or what arrived was unusable
 * ({@code DEFECTIVE_ON_ARRIVAL}).
 *
 * <p>The reason carries the weight here — it is the only account of why the 1-to-1 rule was not
 * followed, so §6 requires it, it is kept on the row, and it goes into the audit queue for the
 * custodian to read (FR-2.10).
 */
public record TurnoverExceptionRequest(
        @NotBlank(message = "Required.") String slotId,
        @NotBlank(message = "Required.") String newAssetId,
        @NotNull(message = "Must be FIRST_INSTALL or DEFECTIVE_ON_ARRIVAL.")
        TurnoverExceptionType exceptionType,
        @NotBlank(message = "Required.")
        @Size(min = 10, message = "Must be at least 10 characters.") String reason,
        /*
         * SRS v1.0 FR-2.10: the unit that arrived defective, which is set to RETIRED ("defective on
         * arrival", for return to the supplier) when the custodian approves. Required for
         * DEFECTIVE_ON_ARRIVAL, refused for FIRST_INSTALL. It is either still IN_STOCK (never
         * installed) or IN_USE in this same slot (installed, then found defective).
         */
        String defectiveAssetId) {
}
