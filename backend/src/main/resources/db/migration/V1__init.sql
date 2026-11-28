-- EduAsset V1 schema (PostgreSQL / Supabase).
-- Covers every table in API-CONTRACT §10, plus the tables the contract needs that §10 leaves out:
--   labs, terms, policy_settings, id_counters, machine_slots, consumable_lots, item_issuances,
--   item_forecasts, purchase_requisitions, condemnations.
-- Conventions: string IDs (never exposed serials), timestamptz, money NUMERIC(12,2),
-- enum tokens as varchar + CHECK (matching edu.cit.eduasset.common.enums).

-- ---------------------------------------------------------------------------
-- Reference / settings
-- ---------------------------------------------------------------------------

CREATE TABLE roles (
    code        varchar(32) PRIMARY KEY,
    portal      varchar(16) CHECK (portal IN ('CENTRAL', 'LAB')),
    description varchar(200) NOT NULL
);

INSERT INTO roles (code, portal, description) VALUES
    ('LAB_ASSISTANT',     'LAB',     'Requisition, turnover scan, report incident, view lab inventory/work orders'),
    ('LAB_MANAGER',       'LAB',     'Lab Assistant rights plus lab-side approvals if assigned'),
    ('CENTRAL_CUSTODIAN', 'CENTRAL', 'Property Office custodian'),
    ('SECOND_APPROVER',   'CENTRAL', 'Confirms verified replacements (two-person rule)'),
    ('TECHNICIAN',        NULL,      'Receives work orders outside the pilot; no portal login');

CREATE TABLE labs (
    lab_id varchar(32) PRIMARY KEY,           -- WIL-LAB-3
    name   varchar(100) NOT NULL UNIQUE       -- WIL Lab 3
);

CREATE TABLE users (
    id            varchar(32) PRIMARY KEY,    -- usr_01
    name          varchar(120) NOT NULL,
    email         varchar(254) NOT NULL UNIQUE,
    password_hash varchar(100),               -- BCrypt; NULL = cannot log in (e.g. TECHNICIAN)
    role          varchar(32) NOT NULL REFERENCES roles (code),
    portal        varchar(16) CHECK (portal IN ('CENTRAL', 'LAB')),
    lab_id        varchar(32) REFERENCES labs (lab_id),  -- lab users only see their own lab
    active        boolean NOT NULL DEFAULT true,
    created_at    timestamptz NOT NULL DEFAULT now()
);

-- Single-row policy (API-CONTRACT §5 /settings/policy).
CREATE TABLE policy_settings (
    id                         smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    variance_normal_pct        numeric(5,2) NOT NULL,
    variance_lock_pct          numeric(5,2) NOT NULL,
    forecast_window_days       integer NOT NULL CHECK (forecast_window_days BETWEEN 1 AND 180),
    low_volume_window_days     integer NOT NULL CHECK (low_volume_window_days BETWEEN 1 AND 180),
    low_volume_issue_threshold integer NOT NULL CHECK (low_volume_issue_threshold BETWEEN 1 AND 20),
    ber_threshold_pct          numeric(5,2) NOT NULL CHECK (ber_threshold_pct BETWEEN 1 AND 100),
    dormant_days               integer NOT NULL CHECK (dormant_days BETWEEN 1 AND 365),
    lot_unit_cost_cutoff       numeric(12,2) NOT NULL CHECK (lot_unit_cost_cutoff > 0),
    updated_by                 varchar(32) REFERENCES users (id),
    updated_at                 timestamptz NOT NULL DEFAULT now(),
    CHECK (variance_normal_pct >= 0 AND variance_normal_pct < variance_lock_pct AND variance_lock_pct <= 100)
);

-- Defaults from the SRS / SEED-DATA (lot cut-off 500 is a placeholder).
INSERT INTO policy_settings (variance_normal_pct, variance_lock_pct, forecast_window_days, low_volume_window_days,
                             low_volume_issue_threshold, ber_threshold_pct, dormant_days, lot_unit_cost_cutoff)
VALUES (25, 50, 14, 42, 3, 50, 60, 500);

-- Academic term for pro-rated variance (FR-1.10).
CREATE TABLE terms (
    term_id               varchar(32) PRIMARY KEY,
    label                 varchar(100) NOT NULL,
    starts_on             date NOT NULL,
    weeks_in_term         integer NOT NULL CHECK (weeks_in_term > 0),
    weeks_elapsed_override integer CHECK (weeks_elapsed_override >= 0),  -- seed/demo only; normally derived from starts_on
    is_current            boolean NOT NULL DEFAULT false
);
CREATE UNIQUE INDEX ux_terms_current ON terms (is_current) WHERE is_current;

-- Human-readable ID allocation (KB-0155, RQ-1027, TO-004, ...). Use UPDATE ... RETURNING.
CREATE TABLE id_counters (
    prefix     varchar(40) PRIMARY KEY,
    next_value bigint NOT NULL CHECK (next_value > 0)
);

-- ---------------------------------------------------------------------------
-- Catalogue and deliveries
-- ---------------------------------------------------------------------------

CREATE TABLE items (
    item_id             varchar(32) PRIMARY KEY,   -- TNR, A4, KB_USB
    name                varchar(160) NOT NULL,
    category            varchar(24) NOT NULL CHECK (category IN ('DURABLE', 'CONSUMABLE', 'DURABLE_PERIPHERAL')),
    unit                varchar(32) NOT NULL,      -- cartridge, ream, unit
    lead_time_days      integer NOT NULL CHECK (lead_time_days BETWEEN 14 AND 21),
    safety_buffer_days  integer NOT NULL CHECK (safety_buffer_days BETWEEN 0 AND 30),
    replacement_value   numeric(12,2) CHECK (replacement_value >= 0),
    unit_cost           numeric(12,2) CHECK (unit_cost >= 0),
    require_one_to_one  boolean NOT NULL DEFAULT false,
    partial_return      boolean NOT NULL DEFAULT false,  -- FR-2.11 filament spools may return PARTIAL
    forecast_stock      integer NOT NULL DEFAULT 0 CHECK (forecast_stock >= 0),  -- ForecastStockService
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE delivery_records (
    delivery_record_id varchar(32) PRIMARY KEY,  -- DR-118, PO-2026-0031
    type               varchar(4) NOT NULL CHECK (type IN ('DR', 'PO')),
    delivered_on       date NOT NULL,
    supplier           varchar(160),
    notes              text,
    created_at         timestamptz NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------------
-- Units, machine slots, lots
-- ---------------------------------------------------------------------------

CREATE TABLE units (
    asset_id             varchar(40) PRIMARY KEY,   -- KB-0152, TNR-WIL-2026-002
    item_id              varchar(32) NOT NULL REFERENCES items (item_id),
    serial_number        varchar(80),
    location             varchar(160) NOT NULL,
    lab_id               varchar(32) REFERENCES labs (lab_id),
    inventory_status     varchar(24) NOT NULL
        CHECK (inventory_status IN ('IN_STOCK', 'IN_USE', 'RETURNED_EMPTY', 'RETURNED_PARTIAL', 'RETIRED')),
    health_state         varchar(24) NOT NULL
        CHECK (health_state IN ('OPERATIONAL', 'NEEDS_MAINTENANCE', 'UNDER_REPAIR', 'CONDEMNED_BER', 'NOT_APPLICABLE')),
    delivery_record_id   varchar(32) NOT NULL REFERENCES delivery_records (delivery_record_id),
    intake_id            varchar(32),               -- FK added after intake_sessions
    issued_ever          boolean NOT NULL DEFAULT false,
    linked_machine_id    varchar(40) REFERENCES units (asset_id),
    slot_id              varchar(32),               -- FK added after machine_slots
    pending_disbursement boolean NOT NULL DEFAULT false,
    qr_payload           varchar(80) NOT NULL,      -- /items/{assetId}; never encodes status
    cumulative_repair_cost numeric(12,2) NOT NULL DEFAULT 0 CHECK (cumulative_repair_cost >= 0),
    last_activity_at     timestamptz,               -- dormant-asset check (FR-3.27)
    version              integer NOT NULL DEFAULT 0,
    created_at           timestamptz NOT NULL DEFAULT now(),
    updated_at           timestamptz NOT NULL DEFAULT now(),
    -- A condemned unit is always retired (terminal).
    CHECK (health_state <> 'CONDEMNED_BER' OR inventory_status = 'RETIRED'),
    -- Only IN_USE units occupy a slot.
    CHECK (slot_id IS NULL OR inventory_status = 'IN_USE')
);
CREATE INDEX ix_units_item ON units (item_id);
CREATE INDEX ix_units_status ON units (inventory_status);
CREATE INDEX ix_units_lab ON units (lab_id);
CREATE INDEX ix_units_delivery ON units (delivery_record_id);

-- 1-to-1 consumable positions on a machine (WIL-PRN-01 / Black).
CREATE TABLE machine_slots (
    slot_id            varchar(32) PRIMARY KEY,   -- PRN01-BLK
    machine_id         varchar(40) NOT NULL REFERENCES units (asset_id),
    slot_name          varchar(40) NOT NULL,
    compatible_item_id varchar(32) REFERENCES items (item_id),
    UNIQUE (machine_id, slot_name)
);

ALTER TABLE units ADD CONSTRAINT fk_units_slot FOREIGN KEY (slot_id) REFERENCES machine_slots (slot_id);
-- At most one IN_USE unit per slot (API-CONTRACT §6).
CREATE UNIQUE INDEX ux_units_one_per_slot ON units (slot_id) WHERE slot_id IS NOT NULL AND inventory_status = 'IN_USE';

CREATE TABLE unit_history (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,  -- internal only
    asset_id   varchar(40) NOT NULL REFERENCES units (asset_id),
    event      varchar(60) NOT NULL,
    actor_id   varchar(32) NOT NULL,          -- users.id or 'system'
    actor_name varchar(120) NOT NULL,
    detail     text,
    at         timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_unit_history_asset ON unit_history (asset_id, at);

-- Low-value, non-returned consumables below the lot cut-off (FR-3.28). No per-unit QR.
CREATE TABLE consumable_lots (
    lot_id             varchar(40) PRIMARY KEY,   -- LOT-A4-2026-001
    item_id            varchar(32) NOT NULL REFERENCES items (item_id),
    delivery_record_id varchar(32) NOT NULL REFERENCES delivery_records (delivery_record_id),
    qty_received       integer NOT NULL CHECK (qty_received > 0),
    qty_on_hand        integer NOT NULL CHECK (qty_on_hand >= 0),
    location           varchar(160) NOT NULL,
    received_at        date NOT NULL,
    version            integer NOT NULL DEFAULT 0,
    CHECK (qty_on_hand <= qty_received)
);
CREATE INDEX ix_lots_item ON consumable_lots (item_id);

-- Issuance history: drives the burn-rate forecast (turnover release, lot issue, unit issue).
CREATE TABLE item_issuances (
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    item_id   varchar(32) NOT NULL REFERENCES items (item_id),
    quantity  integer NOT NULL CHECK (quantity > 0),
    asset_id  varchar(40) REFERENCES units (asset_id),
    lot_id    varchar(40) REFERENCES consumable_lots (lot_id),
    lab_id    varchar(32) REFERENCES labs (lab_id),
    source    varchar(24) NOT NULL CHECK (source IN ('TURNOVER', 'LOT_ISSUE', 'REISSUE', 'REPLACEMENT', 'SEED')),
    actor_id  varchar(32) NOT NULL,
    issued_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_issuances_item_time ON item_issuances (item_id, issued_at);

-- ---------------------------------------------------------------------------
-- Module 1: demand
-- ---------------------------------------------------------------------------

-- Latest computed forecast per item (refreshed by recalculate + nightly job).
CREATE TABLE item_forecasts (
    item_id           varchar(32) PRIMARY KEY REFERENCES items (item_id),
    stock             integer NOT NULL,
    br_window         numeric(10,4) NOT NULL,
    br_season         numeric(10,4) NOT NULL,
    burn_rate         numeric(10,4) NOT NULL,
    window_days       integer NOT NULL,
    basis             varchar(24) NOT NULL
        CHECK (basis IN ('14_DAY', '42_DAY_LOW_VOLUME', 'LAST_TERM_SEASONAL', 'NO_RECENT_USE')),
    days_to_depletion numeric(10,2),             -- NULL when NO_RECENT_USE
    trigger_days      integer NOT NULL,
    status            varchar(24) NOT NULL CHECK (status IN ('OK', 'ALERT_PR_DRAFTED', 'NO_RECENT_USE')),
    projected_demand  integer NOT NULL,
    computed_at       timestamptz NOT NULL
);

CREATE TABLE purchase_requisitions (
    pr_number          varchar(32) PRIMARY KEY,
    item_id            varchar(32) NOT NULL REFERENCES items (item_id),
    requesting_unit    varchar(120) NOT NULL,
    current_stock      integer NOT NULL,
    br_window          numeric(10,4) NOT NULL,
    br_season          numeric(10,4) NOT NULL,
    burn_rate          numeric(10,4) NOT NULL,
    basis              varchar(24) NOT NULL,
    days_to_depletion  numeric(10,2),
    trigger_days       integer NOT NULL,
    projected_demand   integer NOT NULL,
    requested_quantity integer NOT NULL CHECK (requested_quantity > 0),
    status             varchar(24) NOT NULL CHECK (status IN ('DRAFTED', 'PRINTED', 'SUPERSEDED')),
    created_at         timestamptz NOT NULL DEFAULT now()
);
-- One open PR per item.
CREATE UNIQUE INDEX ux_pr_open_item ON purchase_requisitions (item_id) WHERE status <> 'SUPERSEDED';

CREATE TABLE requisitions (
    requisition_id      varchar(32) PRIMARY KEY,   -- RQ-1021
    lab_id              varchar(32) NOT NULL REFERENCES labs (lab_id),
    item_id             varchar(32) NOT NULL REFERENCES items (item_id),
    term_id             varchar(32) REFERENCES terms (term_id),
    quantity            integer NOT NULL CHECK (quantity BETWEEN 1 AND 100),
    unit                varchar(32) NOT NULL,
    baseline_volume     numeric(12,2) NOT NULL,
    expected_volume     numeric(12,2),             -- NULL = NO_BASELINE
    current_term_volume numeric(12,2) NOT NULL,
    variance_percent    numeric(10,2),
    band                varchar(16) NOT NULL CHECK (band IN ('NORMAL', 'ELEVATED', 'ABNORMAL', 'NO_BASELINE')),
    weeks_elapsed       integer NOT NULL,
    weeks_in_term       integer NOT NULL,
    status              varchar(16) NOT NULL CHECK (status IN ('PROCESSED', 'LOCKED', 'APPROVED', 'REJECTED')),
    justification       text,
    requested_by        varchar(32) REFERENCES users (id),
    requested_at        timestamptz NOT NULL,
    decided_by          varchar(32) REFERENCES users (id),
    decided_at          timestamptz,
    decision_reason     text CHECK (decision_reason IS NULL OR char_length(decision_reason) >= 10),
    version             integer NOT NULL DEFAULT 0
);
CREATE INDEX ix_requisitions_status ON requisitions (status);
CREATE INDEX ix_requisitions_lab_item ON requisitions (lab_id, item_id);

CREATE TABLE requisition_events (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    requisition_id varchar(32) NOT NULL REFERENCES requisitions (requisition_id),
    event          varchar(40) NOT NULL,
    actor_id       varchar(32) NOT NULL,
    detail         text,
    at             timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_req_events_req ON requisition_events (requisition_id, at);

-- ---------------------------------------------------------------------------
-- Module 2: turnover
-- ---------------------------------------------------------------------------

CREATE TABLE turnovers (
    turnover_id      varchar(32) PRIMARY KEY,     -- TO-001
    machine_id       varchar(40) NOT NULL REFERENCES units (asset_id),
    slot_id          varchar(32) NOT NULL REFERENCES machine_slots (slot_id),
    item_id          varchar(32) NOT NULL REFERENCES items (item_id),
    location         varchar(160) NOT NULL,
    old_asset_id     varchar(40) REFERENCES units (asset_id),
    old_status       varchar(24) CHECK (old_status IN ('RETURNED_EMPTY', 'RETURNED_PARTIAL')),
    new_asset_id     varchar(40) NOT NULL REFERENCES units (asset_id),
    status           varchar(24) NOT NULL
        CHECK (status IN ('AWAITING_SCAN', 'READY_TO_APPROVE', 'AWAITING_APPROVAL', 'RELEASED')),
    exception_type   varchar(24) CHECK (exception_type IN ('FIRST_INSTALL', 'DEFECTIVE_ON_ARRIVAL')),
    exception_reason text,
    requested_by     varchar(32) REFERENCES users (id),
    requested_at     timestamptz NOT NULL,
    scanned_at       timestamptz,
    approved_by      varchar(32) REFERENCES users (id),
    approved_at      timestamptz,
    version          integer NOT NULL DEFAULT 0,
    CHECK (exception_type IS NULL OR char_length(coalesce(exception_reason, '')) > 0)
);
CREATE INDEX ix_turnovers_status ON turnovers (status);
-- One open turnover per slot.
CREATE UNIQUE INDEX ux_turnovers_open_slot ON turnovers (slot_id) WHERE status <> 'RELEASED';

CREATE TABLE turnover_scans (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    turnover_id      varchar(32) NOT NULL REFERENCES turnovers (turnover_id),
    scanned_asset_id varchar(40) NOT NULL,        -- not an FK: mismatches may be unknown IDs
    return_condition varchar(8) CHECK (return_condition IN ('EMPTY', 'PARTIAL')),
    matched          boolean NOT NULL,
    actor_id         varchar(32) NOT NULL,
    at               timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_turnover_scans_to ON turnover_scans (turnover_id);

-- ---------------------------------------------------------------------------
-- Module 3: incidents, work orders, repairs, condemnations
-- ---------------------------------------------------------------------------

CREATE TABLE work_orders (
    work_order_id varchar(32) PRIMARY KEY,        -- WO-0031
    asset_id      varchar(40) NOT NULL REFERENCES units (asset_id),
    title         varchar(160) NOT NULL,
    description   text,
    status        varchar(24) NOT NULL CHECK (status IN
        ('TICKET_DISPATCHED', 'QUOTE_RECEIVED', 'AWAITING_DECISION', 'CLOSED_REPAIRED', 'CLOSED_REPLACED')),
    quote_amount  numeric(12,2) CHECK (quote_amount >= 0),
    ber_percent   numeric(6,2),
    reported_at   timestamptz NOT NULL,
    closed_at     timestamptz
);
CREATE INDEX ix_work_orders_asset ON work_orders (asset_id);
CREATE INDEX ix_work_orders_status ON work_orders (status);

CREATE TABLE incidents (
    incident_id   varchar(32) PRIMARY KEY,
    asset_id      varchar(40) NOT NULL REFERENCES units (asset_id),
    type          varchar(16) NOT NULL CHECK (type IN ('DEFECT', 'JAM', 'BROKEN')),
    recurring     boolean NOT NULL DEFAULT false,
    description   text NOT NULL,
    photo_path    varchar(400) NOT NULL,          -- Supabase Storage object path (photo required)
    work_order_id varchar(32) REFERENCES work_orders (work_order_id),
    reported_by   varchar(32) NOT NULL REFERENCES users (id),
    reported_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_incidents_asset ON incidents (asset_id);

CREATE TABLE repair_quotes (
    quote_id      varchar(32) PRIMARY KEY,
    asset_id      varchar(40) NOT NULL REFERENCES units (asset_id),
    work_order_id varchar(32) REFERENCES work_orders (work_order_id),
    amount        numeric(12,2) CHECK (amount >= 0),   -- NULL allowed when repairable = false
    repairable    boolean NOT NULL,
    ber_pct       numeric(6,2) NOT NULL,
    status        varchar(16) NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'SUPERSEDED')),
    created_by    varchar(32) REFERENCES users (id),
    created_at    timestamptz NOT NULL DEFAULT now(),
    CHECK (NOT repairable OR amount IS NOT NULL)
);
CREATE INDEX ix_repair_quotes_asset ON repair_quotes (asset_id);

-- Repair ledger (maintenance expense history used for BER).
CREATE TABLE repair_invoices (
    repair_id   varchar(32) PRIMARY KEY,          -- RP-3DP-001
    asset_id    varchar(40) NOT NULL REFERENCES units (asset_id),
    quote_id    varchar(32) REFERENCES repair_quotes (quote_id),
    when_label  varchar(40),                       -- "Month 4" (seed display label)
    description varchar(240) NOT NULL,
    cost        numeric(12,2) NOT NULL CHECK (cost >= 0),
    decision    varchar(24) NOT NULL CHECK (decision IN
        ('REPAIR_APPROVED', 'UNDER_REPAIR', 'RETURNED_TO_SERVICE', 'RECOMMENDED', 'CONDEMNED', 'OVERRIDDEN')),
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_repair_invoices_asset ON repair_invoices (asset_id);

-- The system only RECOMMENDS; a custodian decides.
CREATE TABLE condemnations (
    id              varchar(32) PRIMARY KEY,      -- CD-2026-0019
    asset_id        varchar(40) NOT NULL REFERENCES units (asset_id),
    form_no         varchar(32) NOT NULL UNIQUE,
    ber_pct         numeric(6,2) NOT NULL,
    status          varchar(16) NOT NULL CHECK (status IN ('RECOMMENDED', 'APPROVED', 'OVERRIDDEN')),
    quote_id        varchar(32) REFERENCES repair_quotes (quote_id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    decided_by      varchar(32) REFERENCES users (id),
    decision_reason text,
    decided_at      timestamptz,
    CHECK (status <> 'OVERRIDDEN' OR char_length(coalesce(decision_reason, '')) > 0),
    CHECK (status = 'RECOMMENDED' OR (decided_by IS NOT NULL AND decided_at IS NOT NULL))
);
CREATE UNIQUE INDEX ux_condemnation_open_asset ON condemnations (asset_id) WHERE status = 'RECOMMENDED';

-- ---------------------------------------------------------------------------
-- Module 3: verified replacement
-- ---------------------------------------------------------------------------

CREATE TABLE replacements (
    replacement_id     varchar(32) PRIMARY KEY,   -- RR-0043
    old_asset_id       varchar(40) NOT NULL REFERENCES units (asset_id),
    new_asset_id       varchar(40) REFERENCES units (asset_id),
    reason             text NOT NULL,
    requester_id       varchar(32) REFERENCES users (id),
    requester_name     varchar(120) NOT NULL,
    status             varchar(32) NOT NULL CHECK (status IN
        ('DRAFT', 'OLD_UNIT_VERIFIED', 'PENDING_SECOND_APPROVAL', 'COMPLETED', 'REJECTED')),
    requested_at       timestamptz NOT NULL,
    old_verified_at    timestamptz,
    submitted_by       varchar(32) REFERENCES users (id),
    submitted_at       timestamptz,
    second_approver_id varchar(32) REFERENCES users (id),
    verified_by        varchar(32) REFERENCES users (id),
    completed_at       timestamptz,
    rejected_reason    text,
    version            integer NOT NULL DEFAULT 0,
    CHECK (new_asset_id IS NULL OR new_asset_id <> old_asset_id),
    -- Two-person rule: confirmer differs from submitter.
    CHECK (verified_by IS NULL OR submitted_by IS NULL OR verified_by <> submitted_by)
);
CREATE INDEX ix_replacements_status ON replacements (status);

CREATE TABLE replacement_evidence (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    replacement_id varchar(32) NOT NULL REFERENCES replacements (replacement_id),
    kind           varchar(16) NOT NULL CHECK (kind IN ('OLD_PHOTO', 'NEW_PHOTO')),
    storage_path   varchar(400) NOT NULL,         -- reference, not a blob
    file_name      varchar(200) NOT NULL,
    uploaded_by    varchar(32) NOT NULL REFERENCES users (id),
    uploaded_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (replacement_id, kind)
);

-- ---------------------------------------------------------------------------
-- Integrity: reconciliation, audit flags, audit log
-- ---------------------------------------------------------------------------

CREATE TABLE reconciliation_sessions (
    session_id   varchar(32) PRIMARY KEY,
    room_id      varchar(32) NOT NULL REFERENCES labs (lab_id),
    frequency    varchar(16) NOT NULL CHECK (frequency IN ('ONCE', 'WEEKLY', 'MONTHLY')),
    status       varchar(16) NOT NULL CHECK (status IN ('SCHEDULED', 'IN_PROGRESS', 'FINISHED')),
    next_scan_at timestamptz,
    created_by   varchar(32) NOT NULL REFERENCES users (id),
    created_at   timestamptz NOT NULL DEFAULT now(),
    finished_by  varchar(32) REFERENCES users (id),
    finished_at  timestamptz,
    matched_count    integer,
    missing_count    integer,
    unexpected_count integer
);

CREATE TABLE reconciliation_scans (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    session_id varchar(32) NOT NULL REFERENCES reconciliation_sessions (session_id),
    asset_id   varchar(40) NOT NULL,             -- not an FK: unknown IDs are "unexpected"
    scanned_by varchar(32) NOT NULL REFERENCES users (id),
    at         timestamptz NOT NULL DEFAULT now(),
    UNIQUE (session_id, asset_id)                -- idempotent per session
);

CREATE TABLE audit_flags (
    id          varchar(32) PRIMARY KEY,
    type        varchar(32) NOT NULL CHECK (type IN
        ('DUPLICATE_REPLACEMENT', 'RETIRED_RESCAN', 'UNIT_AGE', 'LOCATION_RATE', 'REJECTED_REPLACEMENT',
         'DORMANT', 'VARIANCE', 'RECONCILIATION', 'TURNOVER_EXCEPTION', 'MISMATCH')),
    severity    varchar(8) NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH')),
    title       varchar(200) NOT NULL,
    entity_id   varchar(40) NOT NULL,
    meta        varchar(200),
    detail      text NOT NULL,
    reviewed    boolean NOT NULL DEFAULT false,
    review_note text,
    reviewed_by varchar(32) REFERENCES users (id),
    reviewed_at timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CHECK (NOT reviewed OR (char_length(coalesce(review_note, '')) >= 10
                            AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL))
);
CREATE INDEX ix_audit_flags_type_reviewed ON audit_flags (type, reviewed);

-- Append-only audit log (API-CONTRACT §9). See docs/db-roles.sql for the INSERT/SELECT-only role.
CREATE TABLE audit_log (
    id          varchar(40) PRIMARY KEY,
    at          timestamptz NOT NULL DEFAULT now(),
    actor_id    varchar(32) NOT NULL,             -- users.id or 'system'
    actor_name  varchar(120) NOT NULL,
    account     varchar(254) NOT NULL,
    action      varchar(60) NOT NULL,
    entity_type varchar(32) NOT NULL,
    entity_id   varchar(40) NOT NULL,
    detail      text
);
CREATE INDEX ix_audit_log_entity ON audit_log (entity_type, entity_id);
CREATE INDEX ix_audit_log_at ON audit_log (at DESC);

CREATE FUNCTION audit_log_block_mutation() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only (% blocked)', TG_OP USING ERRCODE = 'insufficient_privilege';
END;
$$;

CREATE TRIGGER trg_audit_log_no_update_delete
    BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_block_mutation();

CREATE TRIGGER trg_audit_log_no_truncate
    BEFORE TRUNCATE ON audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION audit_log_block_mutation();

-- Unit history is append-only too.
CREATE TRIGGER trg_unit_history_no_update_delete
    BEFORE UPDATE OR DELETE ON unit_history
    FOR EACH ROW EXECUTE FUNCTION audit_log_block_mutation();

-- ---------------------------------------------------------------------------
-- Module 4: intake
-- ---------------------------------------------------------------------------

CREATE TABLE intake_sessions (
    intake_id          varchar(32) PRIMARY KEY,
    delivery_record_id varchar(32) NOT NULL REFERENCES delivery_records (delivery_record_id),
    status             varchar(16) NOT NULL CHECK (status IN ('STARTED', 'SUGGESTED', 'MANUAL', 'CONFIRMED')),
    photo_path         varchar(400),
    suggested_name     varchar(160),
    suggested_category varchar(24),
    confidence         numeric(4,3) CHECK (confidence BETWEEN 0 AND 1),
    name               varchar(160),
    category           varchar(24) CHECK (category IN ('DURABLE', 'CONSUMABLE', 'DURABLE_PERIPHERAL')),
    item_id            varchar(32) REFERENCES items (item_id),
    quantity           integer CHECK (quantity BETWEEN 1 AND 500),  -- staff-typed, never AI-derived
    location           varchar(160),
    unit_cost          numeric(12,2) CHECK (unit_cost >= 0),
    require_one_to_one boolean,
    lot_id             varchar(40) REFERENCES consumable_lots (lot_id),
    created_by         varchar(32) NOT NULL REFERENCES users (id),
    created_at         timestamptz NOT NULL DEFAULT now(),
    confirmed_by       varchar(32) REFERENCES users (id),
    confirmed_at       timestamptz
);

ALTER TABLE units ADD CONSTRAINT fk_units_intake FOREIGN KEY (intake_id) REFERENCES intake_sessions (intake_id);
