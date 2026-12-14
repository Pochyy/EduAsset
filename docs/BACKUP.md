# Database backups and restore test (NFR-R4)

NFR-R4 asks for a **daily database backup** and a **restore verified once a month**. The Supabase Free plan keeps no backups of its own (SDD §7.3, §9), so EduAsset takes its own.

## Nightly backup

The backend has a scheduled job, `BackupJob`. It runs every night at 03:00 Manila time and works like this:

- It runs `pg_dump` against the same database the application uses (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD` from `backend/.env`).
- It writes one file per night, `backups/eduasset-YYYYMMDD-HHmm.dump` (PostgreSQL custom format), inside the `backend` folder.
- It deletes dumps older than **30 days**.
- It records `BACKUP_COMPLETED` or `BACKUP_FAILED` in the audit log. The custodian can see these with `GET /audit-log?action=BACKUP_FAILED`.

### Turn it on

1. Install the PostgreSQL client tools, **version 17 or newer** (the server is PostgreSQL 17). `pg_dump` must be on the `PATH`; if it isn't, set its full path in step 2.
2. In `backend/.env`:
   ```
   BACKUP_ENABLED=true
   # only if pg_dump is not on the PATH:
   BACKUP_PG_DUMP=C:/Program Files/PostgreSQL/17/bin/pg_dump.exe
   # optional; default is backups/ inside backend/
   BACKUP_DIR=D:/EduAsset-backups
   ```
3. Restart the backend. The job runs only while the backend is running.

The dumps contain real data, including staff names. Keep the backup folder private. `backups/` and `*.dump` are git-ignored.

## Monthly restore test

Do this once a month and record the result (date, dump file, outcome) in the project log.

1. Create an empty local database to restore into. **Never restore into the live Supabase project.**
   ```
   createdb -h localhost -U postgres eduasset_restore_test
   ```
2. Restore the newest dump:
   ```
   pg_restore -h localhost -U postgres -d eduasset_restore_test --no-owner --no-privileges backups/eduasset-YYYYMMDD-HHmm.dump
   ```
3. Check that the data is there:
   ```
   psql -h localhost -U postgres -d eduasset_restore_test -c "SELECT count(*) FROM units;" -c "SELECT max(version) FROM flyway_schema_history;" -c "SELECT max(at) FROM audit_log;"
   ```
   - The unit count should match the Master Ledger.
   - The Flyway version should be the latest migration.
   - The newest audit entry should be from the day of the dump.
4. Drop the test database: `dropdb -h localhost -U postgres eduasset_restore_test`.

## Hosting note (NFR-R5)

On the Pro plan, Supabase also keeps daily backups for 7 days and does not pause the project. The SDD (§9) leaves the plan choice to the team. The nightly dump above is needed either way on the Free plan.
