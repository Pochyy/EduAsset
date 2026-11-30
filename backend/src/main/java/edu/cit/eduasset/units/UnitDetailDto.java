package edu.cit.eduasset.units;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * {@code GET /units/{assetId}}: the ledger row plus its append-only history, oldest first
 * (API-CONTRACT section 7). The unit's fields are flattened into the top level, so this is a
 * {@link UnitDto} with one extra {@code history} array.
 *
 * <p>{@code history} is left out entirely for lab users: it names central staff and carries
 * custodian decisions, and the Master Ledger that shows it is a central screen.
 */
public record UnitDetailDto(@JsonUnwrapped UnitDto unit,
                            @JsonInclude(JsonInclude.Include.NON_NULL) List<HistoryEntry> history) {

    /**
     * One {@code unit_history} row. The contract names {@code event}, {@code actor} and {@code at};
     * {@code detail} is the free-text context the writer recorded and may be null.
     */
    public record HistoryEntry(String event, String actor, OffsetDateTime at, String detail) {
    }
}
