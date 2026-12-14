# EduAsset gap report

Checked on 14 December 2026 against `main` at `e3a40c3`.

**Sources:**
- QA 1 report (`docs/qa/QA1-Test-Report-2026-12-09.pdf`, TC-01–09, 19–21, 24, 26–28)
- QA 2 report (`docs/qa/QA2-Test-Report-2026-12-07.pdf`, TC-10–18, 22, 23, 25, 29, 30)
- `docs/API-CONTRACT.md`, `docs/BACKEND-PLAN.md`, `docs/HANDOFF.md`
- the revised SRS (FR-1.01 … NFR-H1)
- the backend and frontend source

**How each item was checked.** Each item was checked in the code:
- controller mappings compared with every contract endpoint;
- the services and migrations each feature would need;
- where each screen gets its data.

The frontend suite was run (65/65 pass, 4 runs of the PR test). The backend was not running during this check, so the QA 1 timings and 404s were not re-measured. They are confirmed in the code instead: no controller exists for any 404 path.

**Database.** Every table the missing features need already exists in `V1__init.sql`:
- `delivery_records`, `intake_sessions`
- `consumable_lots`, `item_issuances`
- `repair_quotes`, `repair_invoices`, `condemnations`
- `replacements`, `replacement_evidence`

New migrations should only be needed for data fixes (see B1).

## Gaps

Size: **S** ≈ under a day, **M** ≈ 1–3 days, **L** ≈ 3+ days.

| ID | Requirement(s) | Test case(s) | What is missing | Back end / Front end / Both | Size | Verified how | Status |
|---|---|---|---|---|---|---|---|
| **B5** | Build (NFR-H1) | All backend tests | `pom.xml` pins `openpdf.version` 2.2.5, which is compiled for Java 21. The project targets Java 17, so a JDK 17 build fails. QA 1 had to pass `-Dopenpdf.version=2.0.3`. | Back end | S | `pom.xml` line 23. The `openpdf-2.2.5.jar` class files are major version 65 (Java 21). `java.version` is 17. | Done (`fix/openpdf-java17`): pinned 2.0.3 (class version 61 = Java 17); 400/400 backend tests pass |
| **B3** | — (test suite) | TC-29 (QA 2) | The "Download PR" UI test timed out in the QA 1 run (64/65). | Front end | S | Passed 65/65 here, and the PR test passed in 4 separate runs (~5 s). QA 1's full run took 36.7 s, so this is a timing flake on a slower machine, not a broken screen. Fix: give the test a longer wait. | Done (`fix/pr-download-test`): Testing Library wait raised from 1 s to 5 s for the whole suite; 65/65 pass. The slow-machine failure could not be reproduced here. |
| **B4** | FR-1.07, NFR-C1 | TC-29 | The PR form prints the drafted time in UTC (23:42 Manila prints as 15:42). | Back end | S | `PurchaseRequisitionPdfLayout` formats `pr.createdAt()` with no zone. Hibernate stores times as UTC (`hibernate.jdbc.time_zone: UTC`), while `AppClock` already knows `Asia/Manila`. | Done (`fix/pr-time-zone`): drafted time converted with `AppClock.zone()`; 3 new unit tests; 403/403 backend tests pass |
| **B1** | FR-2.01, FR-2.08, FR-2.09, FR-2.11 | TC-06, TC-09 | A unit released into a machine slot keeps `lab_id = null` and location "Property storeroom". The lab user then gets 404 on `GET /units/{id}`, and Lab Inventory shows the slot as empty. Units already affected in the dev database: TNR-002, FIL-015, DRM-005. | Both | S | `UnitStatusServiceImpl.transitionIntoSlot` sets `slot_id` but never `lab_id`/`location`. `UnitLedgerService.detail` hides units whose `labId` is null from lab users. `LabInventory.tsx` builds the slot list from `/units` instead of `GET /labs/{labId}/inventory`. | Done (`fix/slot-lab-link`): release copies the machine's lab and location; V3 fixes rows already released; Lab Inventory reads slots from `/labs/{labId}/inventory`. 3 backend + 3 UI tests; 406/406 and 68/68 pass |
| **B6** | NFR-S1 | TC-22 | Two observations: (1) another lab's unit returns 404 instead of 403; (2) an invalid body gets 400 before the role check. | Back end | S (docs only) | (1) Intentional: the comment in `UnitLedgerService.detail` says lab users get 404 so they cannot probe which asset IDs exist. (2) Standard Spring order: the body is validated while binding, before `@PreAuthorize` runs. Neither lets anyone do an unauthorised action. **Recommendation:** keep both and record them in `API-CONTRACT.md`. | Open |
| **G3** | FR-3.08, FR-3.09, NFR-R3 | TC-11, TC-25 | The Master Ledger can change a unit's status, but only in the browser. **No status-change endpoint exists in the contract or the backend plan.** `PATCH /units/{id}` only covers `serialNumber` and `requireOneToOne`. | Both | S | `UnitController` has GET, PATCH (serial / 1-to-1) and reprint-qr only. `UnitStatusService.transition` and `changeHealth` already enforce every rule (409 on an invalid edge, refuses slot units and terminal states). **Needs a decision**, see below. | Open |
| **G2** | FR-3.28, FR-1.02 | TC-10, TC-21 | No `GET /lots` or `POST /lots/{id}/issue`. Issuing from a lot does not record consumption, so lot items never feed the burn rate. | Both | M | No controller. The `consumable_lots` table exists and `IssuanceService` exists. The screens read `seed.lots` (`AppDataContext` initial state). | Open |
| **G1** | FR-3.07, FR-4.01–4.10, NFR-P3, NFR-S4, NFR-R1, NFR-C2 | TC-10, TC-19, TC-20, TC-21, TC-27, TC-28 | Intake, AI and delivery records are missing. Endpoints: `/delivery-records`, `/intake`, `/intake/{id}/photo`, `/manual`, `/confirm`, `/labels`. Also missing: a vision-AI client with the key on the server, a 10 s timeout, a monthly cap and `503 AI_UNAVAILABLE` with a manual fallback. Receive Items simulates the AI and keeps units/lots in browser memory. | Both | L | No controller for any of these paths. The `delivery_records` and `intake_sessions` tables exist. `ReceiveItems.tsx` has "Use sample photo", "Demo: simulate AI service unavailable" and in-memory saves. No AI provider or key is configured anywhere. | Open |
| **G4** | FR-3.13–3.17, FR-3.29, NFR-C1 | TC-13, TC-14, TC-29 | Missing endpoints:<br>• `POST /units/{id}/repairs` (quote, BER, recommendation; never auto-condemn)<br>• `POST /repairs/{id}/return-to-service`<br>• `PUT /condemnations/{id}/decision`<br>• `GET /condemnations/{id}/pdf` | Both | L | No controller. The `repair_quotes`, `repair_invoices` and `condemnations` tables exist. `UnitStatusService.condemn` and `PdfService` exist. `RepairBer.tsx` keeps decisions in the browser. The Central Dashboard card "Repair quote pushes … to …% BER" is drawn from `seed.condemnations`. | Open |
| **G5** | FR-3.18–3.23, FR-3.25 | TC-15, TC-16, TC-17 | Missing endpoints:<br>• `GET /replacements/candidates`<br>• `POST /replacements`<br>• `POST /replacements/{id}/scan-old`, `/verify-new`, `/submit`, `/confirm`, `/reject`<br>The DUPLICATE_REPLACEMENT, UNIT_AGE and REJECTED_REPLACEMENT flags are never raised. | Both | L | No controller. The `replacements` and `replacement_evidence` tables exist. Those three flag types appear only in code comments in `AuditFlagService`. `VerifiedReplacement.tsx` reads `seed.users` and creates local-only flags. | Open |
| **B2** | NFR-P1 | TC-24 | `GET /reorder-alerts` p95 ≈ 3.1 s and `GET /items/{id}/forecast` p95 ≈ 2.9 s (target ≤ 2 s). | Back end | M | `ForecastService.recomputeAll` runs on **every read**, even a single-item forecast. It recomputes every item, and each item takes its own `findById` + `save`, plus a save when stock changed. That is about two database round trips per item to the Supabase pooler in Tokyo. Fix: serve stored `item_forecasts` on reads; recompute on issuance, Recalculate and the nightly job; batch the writes. | Open |
| **N1** | FR-3.24, NFR-S2 | — | **New:** the Central Dashboard's "Recent activity" shows the seed audit log, not the real one. No endpoint reads `audit_log`. | Both | S | `CentralDashboard.tsx` sorts `data.auditLog`, which is `seed.auditLog` (`AppDataContext` initial state). The contract has no audit-log read endpoint. | Open |
| **N2** | NFR-U3 | TC-22 | **New:** the login response has no `labId`. The frontend takes the user's lab from the seed file by email, so a user added to the database but not to the seed has no lab in the UI. | Both | S | `UserDto(id, name, role, portal)`. `AuthContext.toAuthUser` looks up `seed.users`. | Done (`fix/login-lab-id`): login and /auth/me return `labId`; the frontend no longer reads it from the seed file. 407/407 backend, 69/69 UI tests |
| **N3** | FR-4.04 | TC-19, TC-28 | **New:** the category lists disagree. The contract §3 says DURABLE / CONSUMABLE, but intake §8 and the enum also use `DURABLE_PERIPHERAL`. This must be settled before the AI category list is fixed. | Back end (+ docs) | S | `ItemCategory` has `TODO(open question, BACKEND-PLAN)`. | Open |
| **N4** | FR-3.06, FR-4.08 | TC-10, TC-19 | **New:** items and machine slots come from the seed file in the frontend; the contract has no `GET /items`. Once intake (G1) can create a new item, the screens won't see it. | Both | S | `AppDataContext` initial state: `items: seed.items`, `machineSlots: seed.machineSlots`. | Open |
| **X1** | — (SDD) | QA 1 / QA 2 diagram rows | SDD sequence diagrams use different API names from the contract, e.g. `/reconciliations` vs `/reconciliation-sessions`, `/reorder` vs `/reorder-alerts`. | Docs | S | Both QA reports list these as "only the API names differ". | Open |
| **D1** | NFR-R5 | TC-25 | Supabase free plan pauses when idle; the pilot needs a plan that doesn't. | Hosting | — | QA 1 and QA 2. | Not code |
| **D2** | NFR-R4 | TC-25 | Daily backup and a monthly restore test. | Hosting | — | Not run in either QA. | Not code |
| **D3** | NFR-S5, NFR-C2 | TC-23 | HTTPS (only runs locally) and a check of Supabase row-level security and network access. | Hosting | — | QA 2. Passwords are already hashed (`PasswordEncoder` in `AuthService`), and the audit log is protected by triggers (`trg_audit_log_no_update_delete`). | Not code |
| **D4** | NFR-P2 | TC-24 | 30-concurrent-user load test. | Test | — | QA 1 ran only sequential calls. Re-run after B2. | Not code |
| **D5** | NFR-U1 | TC-26 | SUS survey with WIL and Property Office users. | Test | — | Needs participants. | Not code |
| **D6** | NFR-U2, NFR-U4 | TC-27, TC-28 | AI timing and accuracy tests. | Test | — | Possible only after G1, with a labelled photo set. | Not code |

Already in place (checked while looking for gaps):
- the audit log and unit history cannot be edited or deleted (database triggers);
- passwords are hashed;
- the webcam QR scanner exists (`QrScannerDialog.tsx`);
- the dormant, location-rate, variance, reconciliation, turnover-exception, mismatch and retired-rescan flags are raised;
- no backend test is `@Disabled`, and there are 394 backend `@Test` methods.

## Decisions needed before building

1. **G3: how should a status change be saved?** The contract has no endpoint, so either:
   - **(a) recommended:** add `PUT /units/{assetId}/status` (custodian only, body `{ inventoryStatus?, healthState?, reason }`). It calls the existing `UnitStatusService` rules, returns 409 on an invalid move and writes the audit log. It also gets added to `API-CONTRACT.md`.
   - **(b)** treat FR-3.08/3.09 as met by the workflows (turnover, re-issue, repair, condemnation, replacement), and make the Master Ledger status control read-only.
2. **G1: which vision-AI provider?** Also: who holds the API key, and what monthly cap? Until this is decided, the AI client can be built behind a switch, with a stub that always reports "unavailable". The manual path and delivery records work without it.
3. **N3: category list.** Keep `DURABLE_PERIPHERAL`, or map it to `DURABLE`?
4. **B1 data repair.** Fix the units already released with no lab (TNR-002, FIL-015, DRM-005) using a small `V3` data migration that copies the lab and location from the machine. This is safe to re-run.
5. **B6:** keep the current behaviour and document it (recommended)?

## Proposed order of work

One branch and one PR per item. `mvnw test` and `npm run build` must pass before each commit.

| # | Item(s) | Branch | Why this order | Unblocks |
|---|---|---|---|---|
| 1 | B5 | `fix/openpdf-java17` | Everyone must be able to build on JDK 17 first. | All backend work |
| 2 | B3 | `fix/pr-download-test` | Green test suite before changing screens. | — |
| 3 | B4 | `fix/pr-time-zone` | Small, self-contained. | TC-29 |
| 4 | B1 (+ V3 data fix) | `fix/slot-lab-link` | Real data bug; Lab Inventory switches to `/labs/{labId}/inventory`. | TC-06, TC-09 |
| 5 | N2 | `fix/login-lab-id` | Small; removes a seed dependency from sign-in. | TC-22 |
| 6 | B6 + X1 | `docs/contract-notes` | Docs only. | — |
| 7 | G3 | `be/unit-status` | Repairs, condemnations and replacements all move unit status. | TC-11, TC-25 |
| 8 | G2 | `be/lots` | Intake's lot branch needs lots first. | TC-10 (lot part), TC-21 (lot part) |
| 9 | G1 (manual + delivery records first, then AI behind a switch) + N3 + N4 | `be/intake`, then `be/intake-ai` | Units must enter through a delivery record (FR-3.07). Replacement candidates need delivery dates. | TC-10, TC-19, TC-20, TC-21; then TC-27, TC-28 |
| 10 | G4 (+ condemnation PDF) | `be/repairs-condemnation` | Needs G3. | TC-13, TC-14, TC-29 |
| 11 | G5 (+ live flags) | `be/replacements` | Needs G3 and G1 (delivery records), and the old unit may go to repair (FR-3.20 → G4). | TC-15, TC-16, TC-17 |
| 12 | N1 | `be/audit-log-feed` | Small; best after the new actions exist so there is real activity to show. | — |
| 13 | B2 | `fix/forecast-performance` | Last, so the re-measure includes lot issuance from G2. | TC-24 (then D4) |
