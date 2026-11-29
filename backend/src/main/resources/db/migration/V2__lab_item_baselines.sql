-- ---------------------------------------------------------------------------
-- V2: per-lab consumption baselines for the pro-rated variance (FR-1.10, FR-1.15).
--
-- V1 gave `requisitions` somewhere to store H_base, E, C_t and V once computed, but nothing to
-- compute them FROM: the prototype kept the per-lab historical baseline and the consumption so far
-- this term in the client (src/lib/lab.ts labRequisitionCatalog). This table is that source.
--
--   baseline_volume     H_base -- what this lab consumed of this item over the whole of the last
--                       comparable term. 0 means no usable history, which is what produces the
--                       NO_BASELINE band and a locked request in collect-baseline mode (FR-1.15).
--   current_term_volume consumption recorded so far in `term_id`, EXCLUDING any request being
--                       submitted now: POST /requisitions computes C_t = current_term_volume +
--                       quantity. The requisition flow only ever READS this column. It is advanced
--                       by actual consumption (turnover release and lot issue, per §5 "receiving a
--                       consumable adds to stock, and turnover release / lot issue decrement
--                       stock"), not by raising a request, so a request that is locked or rejected
--                       never moves a lab's baseline.
-- ---------------------------------------------------------------------------

CREATE TABLE lab_item_baselines (
    lab_id              varchar(32)  NOT NULL REFERENCES labs (lab_id),
    item_id             varchar(32)  NOT NULL REFERENCES items (item_id),
    term_id             varchar(32)  NOT NULL REFERENCES terms (term_id),
    baseline_volume     numeric(12,2) NOT NULL DEFAULT 0 CHECK (baseline_volume >= 0),
    current_term_volume numeric(12,2) NOT NULL DEFAULT 0 CHECK (current_term_volume >= 0),
    updated_at          timestamptz  NOT NULL DEFAULT now(),
    PRIMARY KEY (lab_id, item_id, term_id)
);

-- POST /requisitions reads one row by all three keys; the primary key already serves that. This
-- index serves the per-term sweep the collect-baseline review and the term report walk.
CREATE INDEX ix_lab_item_baselines_term ON lab_item_baselines (term_id, item_id);
