package edu.cit.eduasset.units;

import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.error.ApiException;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * JdbcTemplate over {@code units} / {@code items}. Deliberately not JPA: Dev B owns the
 * {@code units} entity for the Master Ledger, and these two services must not depend on how that
 * mapping ends up looking.
 */
@Service
class UnitQueryServiceImpl implements UnitQueryService {

    private static final String SNAPSHOT_SQL = """
            SELECT u.asset_id, u.item_id, u.inventory_status, u.health_state, u.slot_id,
                   u.lab_id, u.location, i.partial_return
              FROM units u
              JOIN items i ON i.item_id = u.item_id
             WHERE u.asset_id = ?
            """;

    /**
     * The expected contents of a room. Same projection as {@link #SNAPSHOT_SQL} so both can share
     * {@link #SNAPSHOT_MAPPER}; the predicates are explained on
     * {@link UnitQueryService#expectedInRoom}. Ordered so repeat walks of a room compare cleanly.
     */
    private static final String EXPECTED_IN_ROOM_SQL = """
            SELECT u.asset_id, u.item_id, u.inventory_status, u.health_state, u.slot_id,
                   u.lab_id, u.location, i.partial_return
              FROM units u
              JOIN items i ON i.item_id = u.item_id
             WHERE u.lab_id = ?
               AND i.category = 'DURABLE'
               AND u.inventory_status <> 'RETIRED'
             ORDER BY u.asset_id
            """;

    static final RowMapper<UnitSnapshot> SNAPSHOT_MAPPER = (rs, n) -> new UnitSnapshot(
            rs.getString("asset_id"),
            rs.getString("item_id"),
            InventoryStatus.valueOf(rs.getString("inventory_status")),
            HealthState.valueOf(rs.getString("health_state")),
            rs.getString("slot_id"),
            rs.getString("lab_id"),
            rs.getString("location"),
            rs.getBoolean("partial_return"));

    private final JdbcTemplate jdbc;

    UnitQueryServiceImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean exists(String assetId) {
        if (assetId == null) {
            return false;
        }
        Boolean found = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM units WHERE asset_id = ?)", Boolean.class, assetId);
        return Boolean.TRUE.equals(found);
    }

    @Override
    @Transactional(readOnly = true)
    public String activeUnitInSlot(String slotId) {
        if (slotId == null) {
            return null;
        }
        List<String> held = jdbc.queryForList(
                "SELECT asset_id FROM units WHERE slot_id = ? AND inventory_status = 'IN_USE'",
                String.class, slotId);
        // ux_units_one_per_slot guarantees at most one row.
        return held.isEmpty() ? null : held.get(0);
    }

    @Override
    @Transactional(readOnly = true)
    public String itemIdOf(String assetId) {
        return snapshot(assetId).itemId();
    }

    @Override
    @Transactional(readOnly = true)
    public UnitSnapshot snapshot(String assetId) {
        if (assetId == null) {
            throw ApiException.notFound("Unit", "null");
        }
        List<UnitSnapshot> rows = jdbc.query(SNAPSHOT_SQL, SNAPSHOT_MAPPER, assetId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("Unit", assetId);
        }
        return rows.get(0);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UnitSnapshot> expectedInRoom(String roomId) {
        if (roomId == null) {
            return List.of();
        }
        return jdbc.query(EXPECTED_IN_ROOM_SQL, SNAPSHOT_MAPPER, roomId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean partialReturnAllowed(String assetId) {
        return snapshot(assetId).partialReturnAllowed();
    }
}
