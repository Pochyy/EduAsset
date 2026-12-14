# EduAsset system status (audit of 2026-12-15)

Branch `feat/missing-requirements`, read-only audit. Statuses come from code that was opened, not from the QA reports.

**Source documents.** The brief names `docs/final/` (SRS, SDD, STD, Requirements Inventory, Traceability Matrix). That folder does not exist, and the repository has no STD, Requirements Inventory or Traceability Matrix file. This audit therefore uses:
- `docs/EduAsset_SRS.docx` v1.0: requirement texts and Appendix A, the traceability table that maps requirements to transactions and test cases TC-01 to TC-30.
- `docs/EduAsset_SDD.docx` v1.0: component and endpoint names.

TC titles below are inferred from that table and from the test files, because no STD exists to quote.

**Working tree.** It holds uncommitted work for the FR-1.16 term report: `TermController.java`, edits to `TermEntity.java`, `RequisitionReview.tsx`, `RequisitionIntegrationTest.java` and the docs, plus a new UI test. The audit counts that code as it stands on disk. Nothing was committed.

**Path shorthand.** `be/` = `backend/src/main/java/edu/cit/eduasset/`. `fe/` = `frontend/src/`.

**Status key**
- **DONE**: a screen calls a working endpoint, and the server enforces the rule.
- **FRONT END ONLY**: the screen exists but runs on seed or local data.
- **BACK END ONLY**: the endpoint exists but no screen uses it.
- **PARTIAL**: something specific is missing (named in each row).
- **NOT STARTED**: no code for it.

---

## A) Summary

**10 of 13 transactions are done end-to-end.**

| Status | Transactions | Requirements (66 FR + 20 NFR = 86) |
|---|---|---|
| DONE | 10 (1.1, 1.2, 1.3, 2.1, 2.2, 3.1, 3.3, 3.5, 4.1, 4.2) | 72 |
| PARTIAL | 3 (2.3, 3.2, 3.4) | 10 |
| FRONT END ONLY | 0 | 0 |
| BACK END ONLY | 0 | 0 |
| NOT STARTED | 0 | 4 (all NFR studies or tests: P2, U1, U2, U4) |

**The three partial transactions, one gap each:**
- **2.3 View Lab Inventory.** The list of machine slots comes from the seed file in the browser (`fe/context/AppDataContext.tsx:127`), not from the server.
- **3.2 Report Incident and Track Work Orders.** Work orders never show `QUOTE_RECEIVED` or `AWAITING_DECISION`. No code sets those two statuses.
- **3.4 Perform Verified Replacement.** The second-approver picker lists users from the seed file (`fe/screens/VerifiedReplacement.tsx:49`). The server does check the approver's password and role.

**Other notes:**
- **1.2 (term report) is done in code but not live yet.** Its frontend test fails because the backend that is running started before `GET /terms` was added. The code is also uncommitted.
- **Item names come from the seed file in every screen** (`fe/context/AppDataContext.tsx:126`); the server has no `GET /items`. It works today because the same file seeds the database.

**Build and tests:**
- Backend `mvnw test`: **481 tests, 0 failures**.
- Frontend `npm run build`: **passes**.
- Frontend `vitest` (live backend): **59 passed, 2 failed, 9 skipped**. Both failures are the new term-report test, which got 404 on `GET /terms` from the running backend. Details in section F.

---

## B) Per transaction

| Transaction | Done? | Back end (files) | Front end (files) | What's missing |
|---|---|---|---|---|
| 1.1 Submit Supply Requisition | DONE | `be/demand/requisition/RequisitionController.java:37` POST /requisitions; `RequisitionService.java:97-119` (justification required for ELEVATED, lock and flag for ABNORMAL); `VarianceCalculator.java:39-92` | `fe/screens/LabRequisition.tsx:126` | The on-screen preview of E uses the seeded term (`LabRequisition.tsx:62`, `data.term` from `AppDataContext.tsx:138`). The server recomputes V, so only the preview can drift. |
| 1.2 Review Locked Requisition | DONE (term report uncommitted) | `RequisitionController.java:63` term-report, `:77` approve, `:85` reject; `TermController.java:29` GET /terms (new) | `fe/screens/RequisitionReview.tsx:149` /terms, `:160` term-report, `:201-202` approve/reject | Restart the backend and commit the term-report work. Its UI test then needs to pass. |
| 1.3 Monitor Depletion Forecast and Generate PR Form | DONE | `be/demand/forecast/ForecastCalculator.java:17-76` (BR = max, 42-day low-volume window, NO_RECENT_USE, trigger = lead + buffer); `ForecastController.java:28-50`; `ForecastRefreshJob.java:27` nightly; `PurchaseRequisitionController.java:40-63`; `PurchaseRequisitionService.java:72` | `fe/screens/ReorderAlerts.tsx:142` recalc, `:169` settings, `:192` PR print; `fe/data/remote.ts:281` | Nothing |
| 2.1 Request Replacement Consumable and Scan Spent Unit | DONE | `be/turnover/TurnoverController.java:56` create, `:68` exceptions, `:77` scan; `TurnoverService.java:214-239` (wrong unit → 409 SPENT_UNIT_MISMATCH, kept locked, logged) | `fe/screens/LabTurnoverScan.tsx:231` scan, `:274` create, `:308` exception | Nothing |
| 2.2 Approve Turnover, Exceptions and Disbursement | DONE | `TurnoverController.java:86` PUT approve (custodian); `TurnoverService.java:268-295` | `fe/screens/TurnoverApproval.tsx:140` | Nothing. No reject endpoint, but the SRS asks only for verify and approve (FR-2.07). |
| 2.3 View Lab Inventory | PARTIAL | `be/turnover/LabInventoryController.java:32` GET /labs/{labId}/inventory | `fe/screens/LabInventory.tsx:76` inventory, `:209` issuances, `:248` reissue | Slot names and slot lists come from `seed.machineSlots` (`AppDataContext.tsx:127`, used at `LabInventory.tsx:106,123,236` and `LabDashboard.tsx:48,111`). A slot added in the database will not appear. |
| 3.1 Generate QR Codes and Manage the Master Ledger | DONE | `be/units/UnitController.java:42-78` (list, get, PATCH incl. require-1-to-1, status, reprint); `QrSheetController.java:36,42`; `UnitStatusServiceImpl` single status writer | `fe/screens/MasterLedger.tsx:147,233,268,270,292,322`; `fe/components/QrScannerDialog.tsx` (webcam, `jsqr`) | Nothing |
| 3.2 Report Incident and Track Work Orders | PARTIAL | `be/maintenance/MaintenanceController.java:51` POST /incidents, `:64` GET /work-orders; `IncidentService.java:134-137` creates TICKET_DISPATCHED | `fe/screens/LabReportIncident.tsx:129`; `fe/screens/LabWorkOrders.tsx:93-96` (from `remote.ts:276`) | `QUOTE_RECEIVED` and `AWAITING_DECISION` (`be/common/enums/WorkOrderStatus.java:5-10`) are never set. Logging a quote or a condemnation recommendation does not move the work order. Only `RepairService.java:174` (CLOSED_REPAIRED) and `ReplacementService.java:306` (CLOSED_REPLACED) update it. |
| 3.3 Log Repair Quote and Decide Condemnation | DONE | `be/maintenance/RepairController.java:43-81`; `RepairService.java:33-41` (BER formula, never auto-condemns) | `fe/screens/RepairBer.tsx:188,237,250,266,287` | The condemnation PDF is laid out from the SRS field list. The official CIT Property Office form is still "[form name]" in the SRS, so the layout can't be checked against it. |
| 3.4 Perform Verified Replacement | PARTIAL | `be/replacement/ReplacementController.java:42-98`; `ReplacementService.java:116-129` (candidates), rejected attempt → REJECTED_REPLACEMENT flag | `fe/screens/VerifiedReplacement.tsx:87,127,143,283,304,358,370` | The second-approver list comes from `seed.users` (`VerifiedReplacement.tsx:49`); there is no server endpoint listing approvers. |
| 3.5 Run Reconciliation and Review the Audit Queue | DONE | `be/recon/ReconciliationController.java:41-73`; `ReconciliationService.java:258` missing/unexpected; `be/integrity/IntegrityCheckService.java:40-74` (LOCATION_RATE, DORMANT); `IntegrityCheckJob.java:34` nightly; `be/audit/AuditFlagController.java:42-61` | `fe/screens/Reconciliation.tsx:110,142,164,194,212`; `fe/screens/AuditQueue.tsx:150` | Nothing |
| 4.1 Receive New Items with AI Suggestion | DONE | `be/intake/IntakeController.java:39` suggest, `:46` save; `AiSuggestionService.java:43-89` (fixed categories, no quantity/serial, `AI_CAP_REACHED` at `:74`); `be/intake/DeliveryController.java:28,34` | `fe/screens/ReceiveItems.tsx:124,142,255,305,344` | `eduasset.ai.cost-per-request-php` is an estimate, so the monthly cap counts estimated pesos rather than the real Gemini bill. |
| 4.2 Register Item Manually | DONE | `IntakeService.java:26-36,193-205` (same save path, no AI) | `fe/screens/ReceiveItems.tsx:305` | Nothing |

---

## C) Per requirement

Every row with status DONE has a screen that calls the endpoint shown. The screen files are listed in table B.

### Module 1: Demand

| Req ID | Short requirement | Status | Evidence (file:line) | What's missing | STD test case |
|---|---|---|---|---|---|
| FR-1.01 | Lab submits requisition | DONE | `RequisitionController.java:37`; `LabRequisition.tsx:126` | – | TC-01 |
| FR-1.02 | Record consumption at issue (scan or lot qty) | DONE | `be/lots/LotService.java:78-94`; `LotController.java:35`; `LabInventory.tsx:209` | – | TC-03 |
| FR-1.03 | BR = max(BR_w, BR_season), 14/42-day window | DONE | `ForecastCalculator.java:17-18,46` | – | TC-03 |
| FR-1.04 | D_deplete; "no recent use" when BR = 0 | DONE | `ForecastCalculator.java:20,76`; `ForecastStatus.NO_RECENT_USE` | – | TC-04 |
| FR-1.05 | Configure L_procure, S_buffer, windows | DONE | `ForecastController.java:33`; `ReorderAlerts.tsx:169` | – | TC-04 |
| FR-1.06 | Restock alert when D ≤ L + S | DONE | `ForecastCalculator.java:39` | – | TC-04 |
| FR-1.07 | Pre-generated PR form | DONE | `PurchaseRequisitionController.java:53,63`; `PurchaseRequisitionService.java:72`; `ReorderAlerts.tsx:192` | – | TC-05, TC-29 |
| FR-1.08 | Reorder / depletion dashboard | DONE | `ForecastController.java:43`; `remote.ts:281`; `ReorderAlerts.tsx` | – | TC-04 |
| FR-1.09 | Historical term baseline H_base | DONE | `be/config/seed/RequisitionBaselineBackfill.java:30`; `VarianceCalculator.java:68-74` | – | TC-01 |
| FR-1.10 | Pro-rated V against E | DONE | `VarianceCalculator.java:39-56,68-74` | – | TC-01 |
| FR-1.11 | Auto-process V ≤ normal band | DONE | `VarianceCalculator.java:85-87`; `RequisitionService.java:109` | – | TC-01 |
| FR-1.12 | Elevated band requires justification | DONE | `RequisitionService.java:97-105` | – | TC-01 |
| FR-1.13 | Abnormal band locks, queues, flags | DONE | `VarianceCalculator.java:90`; `RequisitionService.java:119` | – | TC-01, TC-02 |
| FR-1.14 | Approve/reject locked with reason, audited | DONE | `RequisitionController.java:77,85`; `RequisitionReview.tsx:201-202` | – | TC-02 |
| FR-1.15 | No baseline → no V, manual review | DONE | `VarianceCalculator.java:44-46` (NO_BASELINE) | – | TC-01 |
| FR-1.16 | Configure bands; per-term flagged report | DONE (uncommitted) | `PolicyController.java:31`; `RequisitionController.java:63`; `TermController.java:29`; `RequisitionReview.tsx:149,160` | Commit; restart backend; UI test `tc01-02-term-report` must pass | TC-02 |

### Module 2: Turnover

| Req ID | Short requirement | Status | Evidence (file:line) | What's missing | STD test case |
|---|---|---|---|---|---|
| FR-2.01 | Unit linked to machine slot, ≤ 1 IN_USE per slot | DONE | `UnitStatusServiceImpl` slot assignment; V3 migration (slot units take machine's lab) | – | TC-06 |
| FR-2.02 | Custodian marks item "Require 1-to-1 Return" | DONE | `UnitController.java:61` PATCH; `IntakeService.java:203-205`; `MasterLedger.tsx:320-322` | – | TC-06 |
| FR-2.03 | Identify IN_USE unit in slot, prompt scan | DONE | `TurnoverService.java:214-216`; `LabTurnoverScan.tsx:231` | – | TC-07 |
| FR-2.04 | Release only after RETURNED_* or exception | DONE | `TurnoverService.java:135` | – | TC-07 |
| FR-2.05 | Valid scan → RETURNED_EMPTY, unlock | DONE | `TurnoverService.java:214-216` | – | TC-07 |
| FR-2.06 | Wrong unit keeps lock and is logged | DONE | `TurnoverService.java:239` (409 SPENT_UNIT_MISMATCH) | – | TC-07 |
| FR-2.07 | Custodian verifies and approves | DONE | `TurnoverController.java:86`; `TurnoverApproval.tsx:140` | – | TC-08 |
| FR-2.08 | On approval new unit IN_USE in slot | DONE | `TurnoverService.java:268` | – | TC-08 |
| FR-2.09 | Lab inventory with IN_USE per slot | PARTIAL | `LabInventoryController.java:32`; `LabInventory.tsx:76` | Slot list from `seed.machineSlots` (`AppDataContext.tsx:127`) | TC-06, TC-09 |
| FR-2.10 | Exceptions: first install, defective on arrival | DONE | `TurnoverService.java:191-200,277`; `LabTurnoverScan.tsx:308` | – | TC-08 |
| FR-2.11 | Partial spool returned RETURNED_PARTIAL | DONE | `TurnoverService.java:214-215`; `InventoryStatus.RETURNED_PARTIAL` | – | TC-07 |

### Module 3: Units, maintenance, replacement, integrity

| Req ID | Short requirement | Status | Evidence (file:line) | What's missing | STD test case |
|---|---|---|---|---|---|
| FR-3.01 | Unique asset ID per unit | DONE | `IntakeService.java:35-36` | – | TC-10 |
| FR-3.02 | Optional serial number | DONE | `be/intake/IntakeService.java` (serial on save); `be/units/UnitLedgerService.java` (ledger edit); `MasterLedger.tsx` | – | TC-10 |
| FR-3.03 | QR encodes only asset ID | DONE | `IntakeService.java:36`; `QrSheetController.java:17-21` | – | TC-10 |
| FR-3.04 | Printable labels, print-all, reprint | DONE | `QrSheetController.java:36,42`; `UnitController.java:78`; `MasterLedger.tsx:268-270`; `ReceiveItems.tsx:344` | – | TC-10 |
| FR-3.05 | Read QR by webcam | DONE | `fe/components/QrScannerDialog.tsx` (`jsqr` in `frontend/package.json`) | Library differs from the SDD's choice (doc note only) | TC-10 |
| FR-3.06 | Master ledger with status and health | DONE | `UnitController.java:42`; `remote.ts:273`; `MasterLedger.tsx` | – | TC-10 |
| FR-3.07 | Entry only through delivery record | DONE | `IntakeService.java:26-36`; `DeliveryController.java:34` | – | TC-11 |
| FR-3.08 | Inventory state machine | DONE | `UnitStatusServiceImpl`; `UnitController.java:70`; `MasterLedger.tsx:233` | – | TC-11 |
| FR-3.09 | Health states; CONDEMNED → RETIRED | DONE | `RepairService.java:33-41` | – | TC-11, TC-13 |
| FR-3.10 | Report defect with QR, photo, reason | DONE | `MaintenanceController.java:51`; `LabReportIncident.tsx:129` | – | TC-12 |
| FR-3.11 | Recurring defect → NEEDS_MAINTENANCE + ticket | DONE | `IncidentService.java:134-137` | – | TC-12 |
| FR-3.12 | Show work orders and status | PARTIAL | `MaintenanceController.java:64`; `LabWorkOrders.tsx:93-96` | QUOTE_RECEIVED / AWAITING_DECISION never set (`WorkOrderStatus.java:5-10`; only `IncidentService.java:137`, `RepairService.java:174`, `ReplacementService.java:306` write status) | TC-12 |
| FR-3.13 | Log invoices / quotes, cumulative cost | DONE | `RepairController.java:43,49,54`; `RepairBer.tsx:188,237` | – | TC-13 |
| FR-3.14 | BER ratio vs threshold | DONE | `RepairService.java:35-36`; `PolicyDto.java:23` | – | TC-13 |
| FR-3.15 | Below threshold → UNDER_REPAIR → return | DONE | `RepairController.java:59`; `RepairBer.tsx:250` | – | TC-13 |
| FR-3.16 | At/above threshold → recommend, never auto | DONE | `RepairService.java:39-41` | – | TC-13, TC-14 |
| FR-3.17 | Pre-filled condemnation form | PARTIAL | `RepairController.java:81` PDF; `RepairBer.tsx:287` | SRS still says "[form name]"; layout can't be matched to the real Property Office form | TC-14, TC-29 |
| FR-3.18 | Record replacement request fields | DONE | `ReplacementController.java:60`; `VerifiedReplacement.tsx:127` | – | TC-15 |
| FR-3.19 | Candidates only IN_STOCK, never issued | DONE | `ReplacementService.java:116-129` | – | TC-15 |
| FR-3.20 | Old unit RETIRED (or repair) at completion | DONE | `ReplacementService.java:51` | – | TC-15 |
| FR-3.21 | New unit unused, delivered after request | DONE | `ReplacementService.java:53,128` | – | TC-15, TC-16 |
| FR-3.22 | Reject same/used/retired ID and log | DONE | `ReplacementService.java:61-62`; REJECTED_REPLACEMENT flag | – | TC-16 |
| FR-3.23 | Both photos + second person | PARTIAL | `ReplacementController.java:82,92` (SECOND_APPROVER) | Approver picker from `seed.users` (`VerifiedReplacement.tsx:49`) | TC-15, TC-16 |
| FR-3.24 | Uneditable audit log of scans | DONE | `be/resources/db/migration/V1__init.sql:492` `audit_log_block_mutation`; `AuditLogController.java:40` | – | TC-23 |
| FR-3.25 | Suspicious-pattern flags | DONE | `IntegrityCheckService.java:40-50,183`; `ReplacementService.java:61-62`; `AuditQueue.tsx:150` | – | TC-17 |
| FR-3.26 | Scheduled reconciliation, missing/unexpected | DONE | `ReconciliationController.java:41-73`; `ReconciliationService.java:258` | Endpoint names differ from the SDD (doc note only) | TC-18 |
| FR-3.27 | Dormant asset flag (default 60 days) | DONE | `IntegrityCheckService.java:74`; `IntegrityCheckJob.java:34` | – | TC-18 |
| FR-3.28 | Low-value consumables as lots | DONE | `IntakeService.java:34`; `LotService.java:93-94`; `LotController.java:29,35` | – | TC-10 |
| FR-3.29 | Approve or override recommendation | DONE | `RepairController.java:75`; `RepairBer.tsx:266` | – | TC-14 |

### Module 4: Intake

| Req ID | Short requirement | Status | Evidence (file:line) | What's missing | STD test case |
|---|---|---|---|---|---|
| FR-4.01 | Receive form requires DR/PO | DONE | `DeliveryController.java:28,34`; `ReceiveItems.tsx:124,142` | – | TC-19 |
| FR-4.02 | One item type photo per intake | DONE | `IntakeController.java:39`; `ReceiveItems.tsx:255` | – | TC-19 |
| FR-4.03 | Backend calls AI; key never to client | DONE | `AiSuggestionService.java:83`; `AiProperties.java:32` (key masked) | – | TC-19, TC-21 |
| FR-4.04 | Only name + fixed category, JSON | DONE | `AiSuggestionService.java:43,46,89` | – | TC-19 |
| FR-4.05 | Pre-fill, editable | DONE | `ReceiveItems.tsx:255` | – | TC-19 |
| FR-4.06 | Quantity typed by staff | DONE | `IntakeService.java:28` | – | TC-19 |
| FR-4.07 | Explicit confirmation before save | DONE | `IntakeController.java:46`; `ReceiveItems.tsx:305` | – | TC-19 |
| FR-4.08 | One IN_STOCK unit per qty + QR sheet; lot | DONE | `IntakeService.java:34-36`; `ReceiveItems.tsx:344` | – | TC-19 |
| FR-4.09 | Manual form on AI fail / cap | DONE | `AiSuggestionService.java:74` (AI_CAP_REACHED); `PolicyDto.java:30`; `PolicySettingsDialog.tsx:144` | Cost per request is an estimate | TC-20 |
| FR-4.10 | AI never counts, reads serials, decides newness | DONE | `AiSuggestionService.java:46` | – | TC-19 |

### Non-functional

| Req ID | Short requirement | Status | Evidence (file:line) | What's missing | STD test case |
|---|---|---|---|---|---|
| NFR-P1 | Fast page loads and scans under pilot load | PARTIAL | Recon list batched (`ReconciliationService.list`) | Never measured on the hosted system | TC-24 |
| NFR-P2 | Supports pilot user base concurrently | NOT STARTED | – | No load test | TC-24 |
| NFR-P3 | AI prompt or manual fallback | DONE | `AiSuggestionService.java:31` (503 → manual) | – | TC-20 |
| NFR-S1 | Role-based; labs can't approve | DONE | `@PreAuthorize` on each controller (e.g. `RepairController` class, `ReplacementController.java:92`) | – | TC-22 |
| NFR-S2 | Every action tied to account | DONE | `be/auth/security/JwtAuthFilter.java:19-49`; `AuditLogService.record` | – | TC-22, TC-23 |
| NFR-S3 | Audit log uneditable | PARTIAL | `V1__init.sql:492` trigger; V7 RLS | The app connects as the table owner, which could drop the trigger; no separate least-privilege DB role | TC-23 |
| NFR-S4 | AI key on backend only | DONE | `AiProperties.java:32`; key only in `backend/.env` (gitignored) | – | TC-21 |
| NFR-S5 | Encrypted transit, hashed passwords | PARTIAL | BCrypt passwords (`be/config/SecurityConfig.java:62`) | HTTPS depends on hosting; not deployed | TC-23 |
| NFR-R1 | Intake without AI | DONE | `IntakeController.java:46` works without suggest | – | TC-20 |
| NFR-R2 | Records match physical stock | DONE | Reconciliation (FR-3.26) | – | TC-30 |
| NFR-R3 | Status rules on the server | DONE | `UnitStatusServiceImpl` (409 INVALID_STATUS_TRANSITION) | – | TC-25 |
| NFR-R4 | Recoverable after failure | PARTIAL | `be/config/BackupJob.java:39,76` | Off unless `BACKUP_ENABLED=true`; needs pg_dump 17+ on the host | TC-25 |
| NFR-R5 | Risks and mitigations | DONE | Documentation requirement (SRS table) | – | TC-29 |
| NFR-U1 | Rated usable by staff | NOT STARTED | – | Usability study | TC-26 |
| NFR-U2 | AI intake faster than manual | NOT STARTED | – | Timing study | TC-27 |
| NFR-U3 | Two role-based portals | DONE | `fe/App.tsx:68-77` (Central), `:89-94` (Lab) | – | TC-22 |
| NFR-U4 | AI category accuracy measured | NOT STARTED | – | Accuracy study | TC-28 |
| NFR-C1 | Forms have Property Office fields | PARTIAL | PR and condemnation PDFs (`PurchaseRequisitionPdfLayout.java:22`) | Official form names/fields still bracketed in SRS | TC-29 |
| NFR-C2 | RA 10173 compliance | PARTIAL | Role access, hashed passwords, private storage bucket | No privacy notice or data-retention rule found in code | TC-21 |
| NFR-H1 | Browser, ordinary printer, webcam | DONE | `QrScannerDialog.tsx` (webcam); PDFs print from browser | – | TC-30 |

---

## D) TC-01 to TC-30

Without the STD, each TC is matched to the SRS Appendix A rows and to the test files' own titles.
- "UI test" = `frontend/src/test/tc*.test.tsx`, run against the live backend.
- "Backend test" = `backend/src/test/java/**`.
- "Destructive" = needs `E2E_DESTRUCTIVE=1`, because it writes permanent data.

| TC | Covers | Can run now? | Evidence / blocker |
|---|---|---|---|
| TC-01 | Requisition variance bands | Yes (backend); UI blocked | `RequisitionIntegrationTest`, `VarianceCalculatorTest` pass. UI `tc01-02-term-report` fails until the backend is restarted with `GET /terms`. |
| TC-02 | Locked review, per-term report | Yes (backend); UI blocked | Same as TC-01 |
| TC-03 | Burn rate | Yes | `ForecastCalculatorTest`, `DemandHistorySeedForecastTest` pass |
| TC-04 | Depletion and alert | Yes | `ForecastIntegrationTest` passes |
| TC-05 | PR form | Yes | `PurchaseRequisitionIntegrationTest`, `PurchaseRequisitionPdfLayoutTest` pass |
| TC-06 | Slot linkage, require 1-to-1 | Yes | UI `tc06-09-lab-inventory` passes |
| TC-07 | Spent-unit scan | Yes (backend only) | `TurnoverIntegrationTest` passes. There is no UI test file for turnover, so run it by hand. |
| TC-08 | Approve disbursement, exceptions | Yes (backend only) | Same as TC-07 |
| TC-09 | Lab inventory view | Yes | UI `tc06-09` passes |
| TC-10 | Unit identity, QR, lots | Partly | Non-destructive UI tests pass; 3 are destructive and skipped |
| TC-11 | State machine | Partly | Non-destructive UI tests pass; 2 are destructive and skipped |
| TC-12 | Incidents, work orders | Yes | UI `tc12-incidents` passes. Note the FR-3.12 status gap. |
| TC-13 | BER ratio | Partly | UI passes; 1 destructive test skipped |
| TC-14 | Condemnation decision | Partly | UI passes; 2 destructive tests skipped |
| TC-15 | Verified replacement, valid case | Partly | UI passes; 1 destructive test skipped |
| TC-16 | Replacement rejections | Yes | UI `tc15-16` passes |
| TC-17 | Suspicious-pattern flags | Yes | UI `tc17-flags` passes |
| TC-18 | Reconciliation, dormant | Yes | UI `tc18-30` passes |
| TC-19 | AI intake | Yes | `IntakeIntegrationTest`, `AiSuggestionIntegrationTest`, `GeminiVisionAiClientTest` pass. A live run needs the AI key in `backend/.env`. |
| TC-20 | AI down, manual entry, cap | Yes | Backend AI tests; UI FR-4.09 cap tests pass |
| TC-21 | Key security | Yes | `AiProperties` masks the key. Check the browser network tab by hand. |
| TC-22 | Role access, portals | Yes | UI `tc22-access` passes; `AuthIntegrationTest` passes |
| TC-23 | Passwords, sessions, audit log | Yes | UI `tc23` passes; `AuditLogIntegrationTest` passes |
| TC-24 | Performance under pilot load | **Blocked** | Needs a hosted deployment and a load test |
| TC-25 | Server-side rules, availability | Yes | UI `tc23-25-29` passes. The backup part is blocked until the backup job is enabled. |
| TC-26 | Usability rating | **Blocked** | Needs a study with WIL and Property staff |
| TC-27 | AI vs manual timing | **Blocked** | Needs a timed study |
| TC-28 | AI category accuracy | **Blocked** | Needs a labelled photo set and live AI |
| TC-29 | Generated forms | Yes | UI PR PDF test passes. The condemnation PDF test needs a RECOMMENDED condemnation, which the live data has (CD-2026-0019). |
| TC-30 | Match rate per room | Yes | UI `tc18-30` passes |

---

## E) To finish

Ordered database → endpoint → screen. Size: **S** = under a day, **M** = 1–3 days, **L** = more than 3 days or needs people or hosting.

**Database**
1. **S**: Add a least-privilege application role (no DDL, no owner rights on `audit_log`) and connect the backend with it (NFR-S3).
2. **S**: Turn on the backup job: `BACKUP_ENABLED=true` and pg_dump 17+ on the host. Do one restore test (NFR-R4, TC-25).

**Endpoint**
3. **S**: Restart the backend so `GET /terms` is live, then commit the term-report work after its UI test passes (FR-1.16, TC-01/02).
4. **S**: Move work orders to `QUOTE_RECEIVED` when a quote is logged and to `AWAITING_DECISION` when a condemnation is recommended, in `RepairService` (FR-3.12, TC-12).
5. **S**: Add `GET /machine-slots` (or include slots in `/labs/{labId}/inventory`) (FR-2.09).
6. **S**: Add `GET /users?role=SECOND_APPROVER` for the approver picker (FR-3.23).
7. **S**: Add `GET /items` so item names come from the server (cross-cutting).
8. **S**: Set `eduasset.ai.cost-per-request-php` to Gemini's real cost (FR-4.09).

**Screen**
9. **S**: Load machine slots from the new endpoint in `AppDataContext` / `remote.ts`, and drop `seed.machineSlots` (FR-2.09).
10. **S**: Load the approver list from the server in `VerifiedReplacement.tsx:49` (FR-3.23).
11. **S**: Load items from `GET /items`, and the current term from `GET /terms` for the LabRequisition preview (`LabRequisition.tsx:62`).
12. **M**: Write a turnover UI test (TC-07/08). Run the 9 destructive UI tests once on a disposable database.
13. **M**: Get the official CIT Property Office condemnation and PR form names and fields, then match the PDF layouts (FR-3.17, NFR-C1).
14. **S**: Add a privacy notice on sign-in and a data-retention note (NFR-C2).

**Hosting and studies**
15. **M**: Deploy with HTTPS (NFR-S5); NFR-H1 then gets a real-hardware check.
16. **L**: Load test plus timing on the hosted system (NFR-P1, P2, TC-24).
17. **L**: Usability study, AI-vs-manual timing, and AI accuracy set (NFR-U1, U2, U4; TC-26, 27, 28).

---

## F) Build and test results (2026-12-15)

| Command | Result |
|---|---|
| `backend> mvnw.cmd -B test` | **BUILD SUCCESS: 481 tests, 0 failures, 0 errors, 0 skipped** (embedded Postgres) |
| `frontend> npm run build` | **Passes** (`tsc -b` and Vite). One warning: a chunk is over 500 kB. |
| `frontend> npx vitest run` (against the running backend on Supabase) | **10 files: 9 passed, 1 failed. 70 tests: 59 passed, 2 failed, 9 skipped (destructive).** |

**Failures (not fixed; this audit is read-only):**
- `tc01-02-term-report.test.tsx` › "opens on the current term and shows the server's flagged, confirmed, rejected and pending counts"
- `tc01-02-term-report.test.tsx` › "choosing another term loads that term's report"
- Both fail with `GET /terms as custodian returned 404 … "No such endpoint."`

The running backend was started before `TermController.java` was added. The backend's own test for `/terms` (`RequisitionIntegrationTest.termList`) passes. Expected to pass once the backend is restarted.

`mvn` is not on PATH on this machine; the Maven wrapper (`mvnw.cmd`) was used.
