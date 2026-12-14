-- SRS v1.0 FR-4.09 / SDD policy settings: the Property Office sets a monthly AI usage cap, in pesos
-- of AI spend. When this month's spend reaches it, POST /intake/suggest returns 503 AI_CAP_REACHED
-- and staff register the item manually. The SDD leaves the amount open ("[₱ monthly AI cap]"); 500 is
-- the starting value and can be changed in the policy settings.
ALTER TABLE policy_settings
    ADD COLUMN ai_monthly_cap numeric(12, 2) NOT NULL DEFAULT 500 CHECK (ai_monthly_cap >= 0);
