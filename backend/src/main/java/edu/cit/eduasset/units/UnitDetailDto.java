package edu.cit.eduasset.units;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * {@code GET /units/{assetId}}: the ledger row plus its append-only history, oldest first
 * (API-CONTRACT section 7). The unit's fields are flattened into the top level, so this is a
 * {@link UnitDto} with one extra {@code history} array.
 */
public record UnitDetailDto(@JsonUnwrapped UnitDto unit, List<HistoryEntry> history) {

    /**
     * One {@code unit_history} row. The contract names {@code event}, {@code actor} and {@code at};
     * {@code detail} is the free-text context the writer recorded and may be null.
     */
    public record HistoryEntry(String event, String actor, OffsetDateTime at, String detail) {
    }
}
