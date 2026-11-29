package edu.cit.eduasset.units;

import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.enums.Role;
import edu.cit.eduasset.common.error.ApiException;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link UnitQueryService} against the dev seed: the reads turnover, incidents, repairs and
 * replacement rely on before they open a write transaction.
 */
@SpringBootTest
@ActiveProfiles({"test", "dev"})
@Transactional
class UnitQueryServiceTest {

    static EmbeddedPostgres pg;

    static {
        try {
            pg = EmbeddedPostgres.start();
        } catch (Exception ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",        () -> pg.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username",   () -> "postgres");
        registry.add("spring.datasource.password",   () -> "");
        registry.add("eduasset.jwt.secret",          () -> "test-secret-not-for-production-32ch!");
        registry.add("eduasset.jwt.ttl-hours",       () -> "8");
        registry.add("eduasset.supabase.url",        () -> "http://localhost:9999");
        registry.add("eduasset.supabase.secret-key", () -> "test-key");
        registry.add("eduasset.supabase.bucket",     () -> "test-bucket");
        registry.add("eduasset.supabase.signed-url-ttl-seconds", () -> "60");
        registry.add("eduasset.cors.allowed-origins", () -> "http://localhost:5173");
        registry.add("eduasset.seed.path", () -> {
            String base = System.getProperty("user.dir");
            return java.nio.file.Paths.get(base).getParent()
                    .resolve("docs/SEED-DATA.json").toAbsolutePath().toString();
        });
        registry.add("eduasset.seed.user-password",   () -> "DevPassword1!");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired UnitQueryService units;
    @Autowired UnitStatusService status;

    private static final CurrentUser LAB_USER = new AuthenticatedUser(
            "usr_02", "Liza Tan", "lab.assistant@cit.edu", Role.LAB_ASSISTANT, "WIL-LAB-3");

    @Test
    @DisplayName("exists is true for a seeded unit and false for an unknown or null ID")
    void exists() {
        assertThat(units.exists("KB-0150")).isTrue();
        assertThat(units.exists("KB-9999")).isFalse();
        assertThat(units.exists(null)).isFalse();
    }

    @Test
    @DisplayName("snapshot returns the unit's status, health, slot, lab and partial-return flag")
    void snapshotOfASlottedSpool() {
        UnitSnapshot spool = units.snapshot("FIL-WIL-2026-014");

        assertThat(spool.assetId()).isEqualTo("FIL-WIL-2026-014");
        assertThat(spool.itemId()).isEqualTo("PLA");
        assertThat(spool.inventoryStatus()).isEqualTo(InventoryStatus.IN_USE);
        assertThat(spool.healthState()).isEqualTo(HealthState.NOT_APPLICABLE);
        assertThat(spool.slotId()).isEqualTo("3DP1-SPL1");
        assertThat(spool.location()).isEqualTo("WIL Lab 1");
        assertThat(spool.partialReturnAllowed()).isTrue();
        assertThat(spool.isTerminal()).isFalse();
    }

    @Test
    @DisplayName("snapshot of a stock unit has no slot")
    void snapshotOfStockUnit() {
        UnitSnapshot keyboard = units.snapshot("KB-0150");

        assertThat(keyboard.inventoryStatus()).isEqualTo(InventoryStatus.IN_STOCK);
        assertThat(keyboard.healthState()).isEqualTo(HealthState.OPERATIONAL);
        assertThat(keyboard.slotId()).isNull();
        assertThat(keyboard.partialReturnAllowed()).isFalse();
    }

    @Test
    @DisplayName("isTerminal is true for the condemned seed unit")
    void snapshotOfCondemnedUnit() {
        UnitSnapshot condemned = units.snapshot("KB-0007");

        assertThat(condemned.healthState()).isEqualTo(HealthState.CONDEMNED_BER);
        assertThat(condemned.inventoryStatus()).isEqualTo(InventoryStatus.RETIRED);
        assertThat(condemned.isTerminal()).isTrue();
    }

    @Test
    @DisplayName("snapshot of an unknown unit is a 404")
    void snapshotNotFound() {
        assertThatThrownBy(() -> units.snapshot("KB-9999"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).status().value()).isEqualTo(404));
    }

    @Test
    @DisplayName("activeUnitInSlot names the occupant, and is null for an empty or unknown slot")
    void activeUnitInSlot() {
        assertThat(units.activeUnitInSlot("3DP1-SPL1")).isEqualTo("FIL-WIL-2026-014");
        assertThat(units.activeUnitInSlot("3DP1-SPL2")).isNull();
        assertThat(units.activeUnitInSlot("PRN01-BLK")).isNull();
        assertThat(units.activeUnitInSlot("NOPE-01")).isNull();
        assertThat(units.activeUnitInSlot(null)).isNull();
    }

    @Test
    @DisplayName("activeUnitInSlot goes empty once the unit leaves the slot")
    void activeUnitInSlotFollowsTheTransition() {
        status.transitionOutOfSlot("FIL-WIL-2026-014", InventoryStatus.RETURNED_PARTIAL, LAB_USER,
                "Partial return");

        assertThat(units.activeUnitInSlot("3DP1-SPL1")).isNull();
    }

    @Test
    @DisplayName("itemIdOf returns the item, and 404s for an unknown unit")
    void itemIdOf() {
        assertThat(units.itemIdOf("TNR-WIL-2026-002")).isEqualTo("TNR");
        assertThatThrownBy(() -> units.itemIdOf("KB-9999")).isInstanceOf(ApiException.class);
    }

    @Test
    @DisplayName("partialReturnAllowed is true only for the partial-return item (FR-2.11)")
    void partialReturnAllowed() {
        assertThat(units.partialReturnAllowed("FIL-WIL-2026-014")).isTrue();
        assertThat(units.partialReturnAllowed("TNR-WIL-2026-002")).isFalse();
        assertThat(units.partialReturnAllowed("DRM-WIL-2026-004")).isFalse();
        assertThat(units.partialReturnAllowed("KB-0150")).isFalse();
    }
}
