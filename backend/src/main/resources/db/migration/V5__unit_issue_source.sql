-- SRS v1.0 FR-1.02 records consumption "by scanning the unit's QR code for per-unit items, or by
-- entering the quantity issued from its lot". Lot issues already have LOT_ISSUE; a per-unit
-- consumable that is not 1-to-1 (so not a turnover) issued by a QR scan needs its own source.
ALTER TABLE item_issuances DROP CONSTRAINT item_issuances_source_check;
ALTER TABLE item_issuances ADD CONSTRAINT item_issuances_source_check
    CHECK (source IN ('TURNOVER', 'LOT_ISSUE', 'UNIT_ISSUE', 'REISSUE', 'REPLACEMENT', 'SEED'));
