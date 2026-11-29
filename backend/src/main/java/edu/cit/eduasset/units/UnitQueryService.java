package edu.cit.eduasset.units;

/**
 * Read-only queries about units. Dev A owns this alongside {@link UnitStatusService}; turnover,
 * reconciliation, incidents, repairs and verified replacement all read through it.
 *
 * <p>These are plain reads with no transaction requirement, so they are safe to call before you
 * open a write transaction -- use them to validate a request and return a clean 404/409 before any
 * mutation starts.
 */
public interface UnitQueryService {

    /** Returns true when the given assetId exists in the units table. */
    boolean exists(String assetId);

    /**
     * Returns the asset ID of the unit currently {@code IN_USE} in the given slot, or null when the
     * slot is empty.
     *
     * <p>Called by {@code POST /turnovers} -- an empty slot is {@code 409 EMPTY_SLOT} and must be
     * routed to {@code POST /turnovers/exceptions} instead (API-CONTRACT section 6) -- and by
     * {@code POST /units/{assetId}/reissue}, which requires the target slot to be empty.
     *
     * @param slotId the machine slot to inspect; an unknown slot ID returns null rather than
     *               throwing, so check the slot exists yourself if that distinction matters
     */
    String activeUnitInSlot(String slotId);

    /** Returns the item ID for a unit. Throws NOT_FOUND if the unit does not exist. */
    String itemIdOf(String assetId);

    /**
     * Returns the unit's current status, health, slot, lab, location and partial-return flag in one
     * read. This is the call for "what state is this unit in right now, and is it in a slot?".
     *
     * <p>Called by {@code POST /turnovers/{turnoverId}/scan} (is the scanned unit the one
     * {@code IN_USE} in this slot?), {@code POST /incidents} (skip the health change when the unit
     * is already {@code NEEDS_MAINTENANCE}, which {@link UnitStatusService#changeHealth} would
     * reject as a no-op), {@code POST /units/{assetId}/repairs} and
     * {@code POST /replacements/{id}/verify-new} (the old-unit retired/under-repair rule and the
     * new-unit {@code IN_STOCK} rule).
     *
     * @param assetId the unit to read
     * @return the snapshot; never null
     * @throws edu.cit.eduasset.common.error.ApiException 404 when the unit does not exist
     */
    UnitSnapshot snapshot(String assetId);

    /**
     * Returns the units a room is expected to contain: what a reconciliation walk should find
     * (API-CONTRACT §7, FR-3.26). Ordered by asset ID, so two walks of the same room produce the
     * same lists.
     *
     * <p>Three rules define membership, and each one is a decision worth knowing about:
     *
     * <ul>
     *   <li><b>{@code units.lab_id = roomId}</b> — the room is a lab. A unit whose location names
     *       no lab, such as {@code KB-0099} at "WIL workstation 2", belongs to no room and comes
     *       back from a scan as <em>unexpected</em> rather than as somebody else's missing unit.
     *   <li><b>{@code items.category = 'DURABLE'}</b> — consumables are not walked. A toner
     *       cartridge lives in a machine slot and is reconciled by turnover, where the slot itself
     *       is the control. This is why WIL-LAB-3 expects eight units and not the nine the room
     *       physically holds.
     *   <li><b>not {@code RETIRED}</b> — a retired unit is <em>expected to be absent</em>.
     *       Counting one as missing would re-flag every write-off at every future walk.
     * </ul>
     *
     * @param roomId the lab to inspect; an unknown or null room returns an empty list rather than
     *               throwing, so check the room exists yourself if that distinction matters — the
     *               reconciliation endpoint does, and 404s on an unknown room
     * @return the expected units, never null
     */
    java.util.List<UnitSnapshot> expectedInRoom(String roomId);

    /**
     * Returns {@code items.partial_return} for the unit's item: true when this unit may come back
     * {@code RETURNED_PARTIAL} (filament spools, FR-2.11) and be re-issued later.
     *
     * <p>Called by {@code POST /turnovers/{turnoverId}/scan} before accepting
     * {@code returnCondition = PARTIAL}, so a toner cartridge is refused at validation with a
     * field error rather than reaching
     * {@link UnitStatusService#transitionOutOfSlot} and surfacing as a 409. The Turnover Scan
     * screen uses the same flag to decide whether to show the PARTIAL option at all.
     *
     * @param assetId the unit to check
     * @throws edu.cit.eduasset.common.error.ApiException 404 when the unit does not exist
     */
    boolean partialReturnAllowed(String assetId);
}
