-- Rule changes in SRS / SDD v1.0.

-- FR-1.05: 14-21 days is the CIT purchasing default for the procurement lead time, not a limit
-- ("lead time no longer limited to 14-21 days", SDD v1.0); the measured median may replace it.
-- The API accepts 1-365 days (ForecastSettingsRequest).
ALTER TABLE items DROP CONSTRAINT items_lead_time_days_check;
ALTER TABLE items ADD CONSTRAINT items_lead_time_days_check
    CHECK (lead_time_days BETWEEN 1 AND 365);

-- FR-2.10: a unit that is defective on arrival is set to RETIRED with the reason "defective on
-- arrival" (for return to the supplier). A defective-on-arrival turnover exception now names that
-- unit in old_asset_id, and on approval records old_status = RETIRED, so the turnover shows what
-- left the slot (or stock) and what replaced it.
ALTER TABLE turnovers DROP CONSTRAINT turnovers_old_status_check;
ALTER TABLE turnovers ADD CONSTRAINT turnovers_old_status_check
    CHECK (old_status IN ('RETURNED_EMPTY', 'RETURNED_PARTIAL', 'RETIRED'));
