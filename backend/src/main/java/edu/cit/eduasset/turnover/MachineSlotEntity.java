package edu.cit.eduasset.turnover;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A 1-to-1 consumable position on a machine, e.g. {@code WIL-PRN-01/Black} (API-CONTRACT §6,
 * {@code machine_slots} in V1). At most one {@code IN_USE} unit may occupy one, which the partial
 * unique index {@code ux_units_one_per_slot} enforces.
 *
 * <p>Read-only here: slots are created by intake and the dev seed, never by a turnover. The
 * occupant is not a field — it lives on {@code units.slot_id}, and
 * {@link edu.cit.eduasset.units.UnitQueryService#activeUnitInSlot} is the only way this module
 * asks who is in a slot.
 */
@Entity
@Table(name = "machine_slots")
public class MachineSlotEntity {

    @Id
    @Column(name = "slot_id", nullable = false, updatable = false)
    private String slotId;

    @Column(name = "machine_id", nullable = false, updatable = false)
    private String machineId;

    @Column(name = "slot_name", nullable = false, updatable = false)
    private String slotName;

    /**
     * The item this slot takes, or null when the slot is unconstrained. Null means "no
     * constraint", not "no compatible item": every seeded slot leaves it null, and a null must not
     * block a re-issue.
     */
    @Column(name = "compatible_item_id", updatable = false)
    private String compatibleItemId;

    protected MachineSlotEntity() {
    }

    public String getSlotId() {
        return slotId;
    }

    public String getMachineId() {
        return machineId;
    }

    public String getSlotName() {
        return slotName;
    }

    public String getCompatibleItemId() {
        return compatibleItemId;
    }

    /** True when this slot will take the given item: either it is unconstrained or it matches. */
    public boolean accepts(String itemId) {
        return compatibleItemId == null || compatibleItemId.equals(itemId);
    }
}
