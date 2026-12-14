package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.time.AppClock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The drafted time on the Purchase Requisition form (QA 2, TC-29). */
class PurchaseRequisitionPdfLayoutTest {

    private final PurchaseRequisitionPdfLayout layout =
            new PurchaseRequisitionPdfLayout(new AppClock("Asia/Manila"));

    @Test
    @DisplayName("a time stored in UTC prints in Manila time (15:42 UTC is 23:42 in Manila)")
    void utcPrintsAsManila() {
        OffsetDateTime storedUtc = OffsetDateTime.of(2026, 12, 7, 15, 42, 0, 0, ZoneOffset.UTC);

        assertThat(layout.draftedOn(storedUtc)).isEqualTo("7 December 2026, 23:42");
    }

    @Test
    @DisplayName("the date rolls over when Manila is already on the next day")
    void dateRollsOver() {
        OffsetDateTime storedUtc = OffsetDateTime.of(2026, 12, 7, 17, 5, 0, 0, ZoneOffset.UTC);

        assertThat(layout.draftedOn(storedUtc)).isEqualTo("8 December 2026, 01:05");
    }

    @Test
    @DisplayName("a time already in Manila time is printed unchanged")
    void manilaUnchanged() {
        OffsetDateTime manila = OffsetDateTime.of(2026, 12, 7, 23, 42, 0, 0, ZoneOffset.ofHours(8));

        assertThat(layout.draftedOn(manila)).isEqualTo("7 December 2026, 23:42");
    }
}
