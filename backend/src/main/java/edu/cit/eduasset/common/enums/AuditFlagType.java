package edu.cit.eduasset.common.enums;

/**
 * API-CONTRACT §3 plus two values the contract writes as flags elsewhere.
 * TODO(open question, BACKEND-PLAN): TURNOVER_EXCEPTION (§6 exceptions) and MISMATCH (§6 scan) are
 * missing from the §3 list; added here until the contract is updated.
 */
public enum AuditFlagType {
    DUPLICATE_REPLACEMENT,
    RETIRED_RESCAN,
    UNIT_AGE,
    LOCATION_RATE,
    REJECTED_REPLACEMENT,
    DORMANT,
    VARIANCE,
    RECONCILIATION,
    TURNOVER_EXCEPTION,
    MISMATCH
}
