# EduAsset Backend Plan (2 backend devs)

> For Claude Code: this file is the task split for the backend. Read it together with
> `docs/API-CONTRACT.md` (endpoints, payloads, rules), `docs/HANDOFF.md`, `docs/SEED-DATA.json`
> and the SDD (`EduAsset_SDD_Revised.docx`, if placed in `docs/`). The API contract and SDD are the
> source of truth; this file only says who builds what and in what order.
> Do not change the React frontend (`src/`, `design/`) unless the developer asks.

## Stack (from the SDD)

- Spring Boot 3, Java 17, Spring Data JPA, Spring Security (JWT, BCrypt), OpenPDF
- PostgreSQL on Supabase (session pooler, port 5432) + Supabase Storage (private bucket, signed URLs)
- Flyway for migrations
- Backend lives in its own folder: `backend/` at the repo root
- Base package `edu.cit.eduasset` with: `config/`, `common/`, `auth/`, `demand/`, `turnover/`,
  `units/`, `intake/`. Each module: controller → service → repository → entity, DTOs at the controller.
  Modules call each other only through service interfaces.

## Phase 0: shared setup (both devs, together)

1. Create the Spring Boot project in `backend/` with the package layout above.
2. One Flyway migration (`V1__init.sql`) for every table in API-CONTRACT §10.
3. A seed loader (dev profile only) that imports `docs/SEED-DATA.json`.
4. Shared error format (API-CONTRACT §1) and enums (API-CONTRACT §3).
5. Agree the cross-module interfaces (see "Where the work connects") and commit stubs.
6. Git: branch per module (`be/auth`, `be/demand`, ...), PRs into `backend`.

## Dev A: platform, demand, turnover, integrity

**Platform (first, it unblocks Dev B)**
- `POST /auth/login`, `GET /auth/me`: JWT (8 h), BCrypt, `403 WRONG_PORTAL`
- Role checks per SDD §7.1 (`@PreAuthorize`); lab users only see their own lab
- `AuditLogService.record()` in the same transaction as the change; audit log append-only
  (DB role with INSERT/SELECT only + trigger blocking UPDATE/DELETE)
- Global error handler, CORS, `CurrentUser` helper

**Module 1: demand** (API-CONTRACT §5)
- Forecast: BR = max(BR_w, BR_season), 14/42-day window, days to depletion, NO_RECENT_USE
- `GET /reorder-alerts`, `POST /reorder-alerts/recalculate`
- `PUT /items/{id}/forecast-settings`, `GET/PUT /settings/policy`
- Purchase Requisition PDF (OpenPDF)
- `POST /requisitions` with pro-rated variance, four bands, lock, NO_BASELINE
- Approve/reject (reason ≥ 10 chars), term report
- Nightly `@Scheduled` forecast refresh

**Module 2: turnover** (API-CONTRACT §6)
- Machine slots (max one IN_USE unit per slot)
- `POST /turnovers`, `/turnovers/{id}/scan` (match → RETURNED_EMPTY/PARTIAL; mismatch → 409 + audit)
- `/turnovers/exceptions` (FIRST_INSTALL, DEFECTIVE_ON_ARRIVAL)
- `PUT /turnovers/{id}/approve`
- `GET /labs/{labId}/inventory`, `POST /units/{id}/reissue`

**Integrity** (API-CONTRACT §7, last part)
- `GET /audit-flags`, `POST /audit-flags/{id}/review` (note ≥ 10 chars)
- Reconciliation sessions: create/schedule, scans (idempotent), finish (matched/missing/unexpected)
- Suspicious-pattern checks + nightly dormant-asset job (FR-3.25, FR-3.27)

**Screens served:** Login, Central Dashboard, Reorder Alerts, Requisition Review, Turnover Approval,
Reconciliation, Audit Queue, Lab Dashboard, Lab Inventory, Supply Requisition, Turnover Scan.

**Shared services owned by Dev A (called by Dev B)**
- `UnitStatusService`: every inventory-status and health-state change for a unit goes through it.
  Enforces the API-CONTRACT §3 transitions (`409 INVALID_STATUS_TRANSITION`), and writes a
  `unit_history` row and an audit entry in the caller's transaction. Slot assignment, slot clearing
  and condemnation are single methods because the `units` CHECK constraints couple slot and status.
- `UnitQueryService`: existence, current status/slot snapshot, slot occupancy and the FR-2.11
  partial-return flag. Called by turnover, reconciliation, incidents, repairs and replacement.

## Dev B: units, repairs, replacements, AI intake

**Shared services (first, alongside Dev A's platform)**
- `units` entity + the Master Ledger read models (`UnitStatusService` and `UnitQueryService`
  moved to Dev A; call them, do not re-implement the transition rules)
- `StorageService` for Supabase Storage (upload with server key, short-lived signed URLs)

**Module 3: units and repairs** (API-CONTRACT §7)
- `GET /units`, `GET/PATCH /units/{id}`, unit history, `POST /units/{id}/reprint-qr`
- `POST /incidents` (multipart, photo required; recurring → NEEDS_MAINTENANCE + work order)
- `GET /work-orders`
- `POST /units/{id}/repairs` with BER; system only RECOMMENDS condemnation
- `POST /repairs/{id}/return-to-service`
- `PUT /condemnations/{id}/decision` (APPROVE / OVERRIDE with reason), `GET /condemnations/{id}/pdf`
- `GET /lots`, `POST /lots/{id}/issue` (no per-unit QR)

**Module 3: verified replacement**
- candidates, `POST /replacements`, `scan-old`, `verify-new` (four rules), `submit` (two photos)
- `confirm` by SECOND_APPROVER (must be a different user), `reject` → REJECTED_REPLACEMENT flag

**Module 4: AI intake** (API-CONTRACT §8)
- `GET /delivery-records`, `POST /intake`, `POST /intake/{id}/photo`
- `VisionAiClient` interface + `HttpVisionAiClient`: 10 s timeout, category whitelist,
  `503 AI_UNAVAILABLE`, API key in env var only
- `POST /intake/{id}/manual`, `POST /intake/{id}/confirm` (lot branch vs unit branch)
- `GET /intake/{id}/labels` + label sheet PDF (24 per A4)

**Screens served:** Master Ledger, Repair & BER, Verified Replacement, Receive New Items,
Report Incident, Work Orders.

## Where the work connects

| Interface | Owner | Used by |
|---|---|---|
| `AuditLogService`, `CurrentUser`, JWT filter | A | everyone |
| `AuditFlagService.create(...)` | A | B (replacement rejection) |
| `UnitStatusService` (status, health, slot, condemn), `UnitQueryService` | A | B (incidents, repairs, condemnation, replacement), A (turnover, reconciliation) |
| `ForecastStockService.adjust(itemId, delta)` | A | B (lot issue, lot intake) |
| `PdfService` (OpenPDF base) | A | B (condemnation form, labels) |

Commit these interfaces as stubs in Phase 0 so each dev can work independently.

## Open questions to settle with the frontend dev

- HANDOFF.md says MySQL; SDD and API contract say PostgreSQL on Supabase → use PostgreSQL.
- `ItemCategory` is `DURABLE | CONSUMABLE` but intake uses `DURABLE_PERIPHERAL`; settle one list.
- ~~`TURNOVER_EXCEPTION` and `MISMATCH` are written as flags but missing from `AuditFlagType`.~~
  **Settled.** Both were added to `AuditFlagType`, but only `TURNOVER_EXCEPTION` is used.
  `AuditFlagType.MISMATCH` is **deliberately unused** and nothing creates a flag with it: FR-2.06
  says a mismatched turnover scan keeps issuance locked and records the scan in the *audit log*,
  and the SDD pseudocode calls `AuditLog.record` alone; FR-2.10 puts only turnover exceptions in
  the custodian's audit queue. So a mismatch writes a `MISMATCH` **audit entry** plus its
  `turnover_scans` row, and raises no flag — `TurnoverIntegrationTest.noAuditFlagForMismatch`
  pins that. The enum value is kept so the token is not silently reused for something else; remove
  it only if the queue is ever given a mismatch lane.
  - Mechanically, that evidence has to outlive the `409`, which would otherwise roll it back with
    the rest of the transaction. `MismatchRecorder` is `@Transactional(REQUIRES_NEW)` and commits
    before `TurnoverService.scan` throws. One consequence: it cannot see an uncommitted turnover,
    so a test that creates a turnover and then provokes a mismatch on it in the same transaction
    fails the `turnover_id` foreign key. Scan against committed rows.
- ~~`item_issuances.lab_id` comes from `actor.labId()`, which is null for a `CENTRAL_CUSTODIAN`.~~
  **Fixed.** `IssuanceService.record` now takes the destination lab explicitly, with the
  two-argument overload kept for a lab user issuing inside their own lab. Turnover release and
  partial-return re-issue both pass the lab resolved from the machine
  (`snapshot(machineId).labId()`), so a custodian-approved release is attributed to the lab the
  stock went to rather than to nobody. A `labId` naming no lab is rejected before the row is
  written. See `IssuanceService`'s class Javadoc for which lab each flow should pass — lot issues
  and replacement issues have the same shape and should pass the lot's or the replaced unit's lab,
  not the actor's.
- API-CONTRACT says Module 4 "still describes the old design"; confirm it is current.
- `RETURNED_EMPTY → RETIRED` (scrapping a spent cartridge) is not in the §3 transition list.
  `UnitStatusService` rejects it with `409 INVALID_STATUS_TRANSITION`. Confirm whether spent
  consumables are ever formally retired, or whether `RETURNED_EMPTY` is their terminal state.
- `IN_STOCK → RETIRED` (writing off stock that was never issued) is likewise not in §3 and is
  rejected. Confirm how a damaged never-issued unit leaves the ledger — condemnation via
  `PUT /condemnations/{id}/decision`, or a new transition.
- `NEEDS_MAINTENANCE → NEEDS_MAINTENANCE` is rejected as a no-op transition, so a second recurring
  incident on an already-flagged unit would 409. `POST /incidents` must read
  `UnitQueryService.snapshot(...)` and skip the health change when it is already
  `NEEDS_MAINTENANCE`. Confirm that, or decide the service should treat it as idempotent.
- No §3 edge leaves `NOT_APPLICABLE`, so health changes on consumables are rejected. Confirm no
  consumable ever acquires a health state.
- **`LOCATION_RATE` has no stated rule.** Nothing in the SRS or the SDD defines "replacement rate
  far above peer locations"; seed flag `f9` only describes it narratively ("about 4x as often").
  `IntegrityCheckService` flags a lab when its completed replacements in the last
  `policy.forecastWindowDays` are at least **2.0x** the median of the other labs' counts
  (`LOCATION_RATE_MULTIPLE`) **and** it has at least **3** of its own in that window
  (`LOCATION_RATE_MIN_REPLACEMENTS`, so one replacement in a quiet period is not a 2x outlier
  against peers who did none). Both numbers are assumptions and are named constants in that class.
  Confirm with WIL: is 2x the median the comparison they mean, is 3 replacements the right floor,
  and is the forecast window the right period, or should the dormancy window or a term be used?
- **Which units count as "in a room" for reconciliation.** `UnitQueryService.expectedInRoom` uses
  `items.category = 'DURABLE'`, which is what the frontend does and what makes WIL-LAB-3 come to 8
  expected units rather than 9 — `TNR-WIL-2026-001` is a CONSUMABLE sitting in that lab. Confirm
  that consumables in machine slots are reconciled by turnover alone and are never walked as part
  of a room scan. Related to the `DURABLE_PERIPHERAL` question above: if that category is kept, it
  almost certainly belongs in the expected set too.
- **Reconciliation flag granularity.** §7 says "one `RECONCILIATION` audit flag per discrepancy",
  so each flag's `entityId` is the missing or unexpected **asset ID**. The prototype and seed flag
  `f10` are room-level (`entityId = "WIL-LAB-3"`). Confirm the per-asset reading; the room-level
  summary is still on the session row as `matched_count` / `missing_count` / `unexpected_count`.

## Definition of done per endpoint

- Matches API-CONTRACT payloads, validation and error codes
- Role check in place; audit entry written for every mutation
- Integration test (Spring Boot test + Testcontainers or a test DB)
- Works with the seed data the screens use
