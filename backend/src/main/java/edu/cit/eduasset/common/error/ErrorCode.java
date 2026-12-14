package edu.cit.eduasset.common.error;

/** Error codes named in API-CONTRACT.md, plus generic ones. Add new codes here, not as literals. */
public final class ErrorCode {

    // Generic
    public static final String VALIDATION_FAILED = "VALIDATION_FAILED";
    public static final String BAD_REQUEST = "BAD_REQUEST";
    public static final String UNAUTHORIZED = "UNAUTHORIZED";
    public static final String FORBIDDEN = "FORBIDDEN";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String CONFLICT = "CONFLICT";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";

    // §4 Auth
    public static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    public static final String WRONG_PORTAL = "WRONG_PORTAL";

    // §3 / §9 Status
    public static final String INVALID_STATUS_TRANSITION = "INVALID_STATUS_TRANSITION";

    // §7 Audit queue
    /**
     * A VARIANCE flag is decided in Requisition Review, not the audit queue (docs/HANDOFF.md).
     * The 409 carries {@code requisitionId} so the client can link straight to that review.
     */
    public static final String VARIANCE_REVIEWED_IN_REQUISITIONS = "VARIANCE_REVIEWED_IN_REQUISITIONS";

    // §6 Turnover
    public static final String EMPTY_SLOT = "EMPTY_SLOT";
    public static final String SPENT_UNIT_MISMATCH = "SPENT_UNIT_MISMATCH";

    // §7 Replacement
    public static final String OLD_UNIT_MISMATCH = "OLD_UNIT_MISMATCH";

    // §7 Reconciliation
    /** A finished session accepts no more scans and cannot be finished again (FR-3.26). */
    public static final String SESSION_FINISHED = "SESSION_FINISHED";
    /** The same asset ID was scanned twice in one session; scans are idempotent per session. */
    public static final String DUPLICATE_SCAN = "DUPLICATE_SCAN";

    // §8 Intake
    public static final String AI_UNAVAILABLE = "AI_UNAVAILABLE";
    /** SRS v1.0 FR-4.09: this month's AI spend has reached the Property Office's cap. */
    public static final String AI_CAP_REACHED = "AI_CAP_REACHED";

    // §9 Photos
    /** Supabase Storage refused or did not answer an upload or signing request. */
    public static final String STORAGE_UNAVAILABLE = "STORAGE_UNAVAILABLE";

    private ErrorCode() {
    }
}
