-- NFR-C2 (RA 10173) and NFR-S3, SDD section 4.4: no data is reachable except through the backend.
--
-- Supabase exposes every table in "public" through its auto-generated REST API to the "anon" and
-- "authenticated" roles. EduAsset never uses that API (the browser only calls the Spring Boot
-- backend), so:
--   1. Row Level Security is switched on for every table, with no policies: those API roles see and
--      change nothing. The backend connects as the tables' owner, which RLS does not restrict, so it
--      is unaffected.
--   2. Where those roles exist (Supabase), their table privileges are revoked as well.
-- The audit log stays append-only through the triggers from V1 (trg_audit_log_no_update_delete,
-- trg_unit_history_no_update_delete), which hold for every role, the owner included.

-- flyway_schema_history is skipped: Flyway holds it locked from its own connection while this
-- migration runs, so altering it here would wait forever. It holds no application data, and step 2
-- revokes the API roles' access to it like every other table.
DO $$
DECLARE
    t record;
BEGIN
    FOR t IN SELECT tablename FROM pg_tables
              WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY', t.tablename);
    END LOOP;
END $$;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anon') THEN
        EXECUTE 'REVOKE ALL ON ALL TABLES IN SCHEMA public FROM anon';
        EXECUTE 'REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM anon';
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'authenticated') THEN
        EXECUTE 'REVOKE ALL ON ALL TABLES IN SCHEMA public FROM authenticated';
        EXECUTE 'REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM authenticated';
    END IF;
END $$;
