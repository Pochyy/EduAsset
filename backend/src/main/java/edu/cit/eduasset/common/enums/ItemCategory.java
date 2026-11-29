package edu.cit.eduasset.common.enums;

/**
 * API-CONTRACT §3 lists DURABLE and CONSUMABLE.
 * TODO(open question, BACKEND-PLAN): intake (§8) sends DURABLE_PERIPHERAL. Kept here until the
 * frontend dev settles one list; treat it as a durable for every rule.
 */
public enum ItemCategory {
    DURABLE,
    CONSUMABLE,
    DURABLE_PERIPHERAL;

    public boolean isDurable() {
        return this != CONSUMABLE;
    }
}
