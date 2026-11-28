-- Run this once against your Supabase database (SQL editor or psql) as the postgres superuser.
-- It creates the application role that Phase 0 describes and restricts audit_log to INSERT + SELECT.
-- Never run this inside a Flyway migration (Supabase limits DDL permissions for the app user).
--
-- Replace the placeholders before running.

CREATE ROLE eduasset_app LOGIN PASSWORD 'replace-with-strong-password';

-- Allow full access to application tables.
GRANT CONNECT ON DATABASE postgres TO eduasset_app;
GRANT USAGE ON SCHEMA public TO eduasset_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO eduasset_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO eduasset_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO eduasset_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO eduasset_app;

-- audit_log: revoke everything and re-add only INSERT + SELECT.
REVOKE UPDATE, DELETE, TRUNCATE ON audit_log FROM eduasset_app;
-- (The trigger already blocks UPDATE/DELETE; this removes the grant as a second layer.)

-- unit_history: revoke UPDATE + DELETE.
REVOKE UPDATE, DELETE ON unit_history FROM eduasset_app;
