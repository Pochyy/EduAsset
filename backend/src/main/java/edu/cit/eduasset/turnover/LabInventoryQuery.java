package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.enums.InventoryStatus;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The read behind {@code GET /labs/{labId}/inventory} (API-CONTRACT section 6).
 *
 * <p>JdbcTemplate rather than JPA, for the same reason {@code UnitQueryServiceImpl} is: this is a
 * projection across {@code machine_slots}, {@code units} and {@code items}, and {@code units} is
 * Dev A's table whose eventual Master Ledger mapping this must not depend on.
 *
 * <p>A lab's inventory is two questions in one list. Which of its slots are filled, and which
 * partial spools are out of a slot waiting to go back in (FR-2.11)? The first is a left join from
 * the slots, so an empty slot still produces a row with nulls. The second is a separate read,
 * because those units have no slot to join through.
 */
@Repository
class LabInventoryQuery {

    /**
     * Slots belonging to the lab's machines, with the occupying unit or nulls.
     *
     * <p>The occupant is joined on {@code inventory_status = 'IN_USE'} as well as {@code slot_id}.
     * The schema already guarantees that pairing, and saying so keeps the join honest if a row
     * ever slips past the CHECK.
     */
    private static final String SLOT_ROWS = """
            SELECT s.slot_id, s.machine_id, s.slot_name, s.compatible_item_id,
                   u.asset_id, u.item_id, i.name AS item_name, u.inventory_status, u.location
              FROM machine_slots s
              JOIN units m ON m.asset_id = s.machine_id
              LEFT JOIN units u ON u.slot_id = s.slot_id AND u.inventory_status = 'IN_USE'
              LEFT JOIN items i ON i.item_id = u.item_id
             WHERE m.lab_id = ?
             ORDER BY s.slot_id
            """;

    /**
     * Partial-return units in the lab that currently occupy no slot. {@code RETURNED_EMPTY} units
     * are deliberately absent: a spent cartridge is not inventory the lab can use, while a partial
     * spool is.
     */
    private static final String PARTIAL_ROWS = """
            SELECT u.asset_id, u.item_id, i.name AS item_name, u.inventory_status, u.location
              FROM units u
              JOIN items i ON i.item_id = u.item_id
             WHERE u.lab_id = ?
               AND u.inventory_status = 'RETURNED_PARTIAL'
               AND u.slot_id IS NULL
             ORDER BY u.asset_id
            """;

    /** The slots alone, for one lab or (null) every lab. The lab is the machine's. */
    private static final String SLOTS = """
            SELECT s.slot_id, s.machine_id, s.slot_name, m.lab_id
              FROM machine_slots s
              JOIN units m ON m.asset_id = s.machine_id
             WHERE CAST(? AS varchar) IS NULL OR m.lab_id = ?
             ORDER BY s.slot_id
            """;

    private static final RowMapper<LabInventoryRow> SLOT_MAPPER = (rs, n) -> new LabInventoryRow(
            rs.getString("machine_id"),
            rs.getString("slot_id"),
            rs.getString("slot_name"),
            rs.getString("compatible_item_id"),
            rs.getString("asset_id"),
            rs.getString("item_id"),
            rs.getString("item_name"),
            status(rs.getString("inventory_status")),
            rs.getString("location"));

    private static final RowMapper<LabInventoryRow> PARTIAL_MAPPER = (rs, n) -> new LabInventoryRow(
            null,
            null,
            null,
            null,
            rs.getString("asset_id"),
            rs.getString("item_id"),
            rs.getString("item_name"),
            status(rs.getString("inventory_status")),
            rs.getString("location"));

    private final JdbcTemplate jdbc;

    LabInventoryQuery(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    boolean labExists(String labId) {
        if (labId == null) {
            return false;
        }
        Boolean found = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM labs WHERE lab_id = ?)", Boolean.class, labId);
        return Boolean.TRUE.equals(found);
    }

    /**
     * The lab's rows in one documented order: slot rows by {@code slotId}, then unslotted partial
     * units by {@code assetId}. Clients render this as a single table, so the order is part of the
     * contract rather than whatever the planner returns.
     */
    @Transactional(readOnly = true)
    List<LabInventoryRow> rowsFor(String labId) {
        List<LabInventoryRow> rows = new ArrayList<>(jdbc.query(SLOT_ROWS, SLOT_MAPPER, labId));
        rows.addAll(jdbc.query(PARTIAL_ROWS, PARTIAL_MAPPER, labId));
        return rows;
    }

    /** Slots of one lab's machines, or of every lab when {@code labId} is null. */
    @Transactional(readOnly = true)
    List<MachineSlotDto> slots(String labId) {
        return jdbc.query(SLOTS, (rs, n) -> new MachineSlotDto(
                rs.getString("slot_id"),
                rs.getString("machine_id"),
                rs.getString("slot_name"),
                rs.getString("lab_id")), labId, labId);
    }

    private static InventoryStatus status(String token) {
        return token == null ? null : InventoryStatus.valueOf(token);
    }
}
