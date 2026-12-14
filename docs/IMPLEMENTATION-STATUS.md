# EduAsset implementation status

Checked on 14 December 2026 against the documents, not the QA reports. Updated the same day for the v1.0 documents.

## Sources

**Requirements and design:**
- `docs/EduAsset_SRS.docx`, **v1.0** (CIT-U CCS template; 13 transactions; requirements FR-1.01 … NFR-H1)
- `docs/EduAsset_SDD.docx`, v1.0 (component descriptions, endpoint tables, screen map)
- `docs/EduAsset_Proposal.docx`

These replace the earlier `*_Revised.docx` files. The "Related TC" column follows the SRS v1.0 traceability table, which uses the STD numbering TC-01 … TC-30. No separate STD document is in the repo.

### What changed in v1.0 (and what that means for the code)

| Requirement | Change in the document | Effect on the code |
|---|---|---|
| FR-1.02 | Consumption is recorded on issue: by a unit scan, **or by entering the quantity issued from a lot**. SDD: `POST /issuances`. | Lot issuance is missing (back end), so is the endpoint. |
| FR-1.05 | SDD: lead time "no longer limited to 14–21 days"; 14–21 is only the **default**. | **New gap:** both sides still refuse anything outside 14–21 (`ForecastSettingsRequest @Min(14) @Max(21)`, `ReorderAlerts.tsx` line 121). |
| FR-2.10 | A defective-on-arrival unit is **set to RETIRED** with the reason "defective on arrival". | **New gap:** the exception takes only the new unit for an empty slot; the defective unit is never named or retired. |
| FR-2.11 | A partial spool swap goes through the normal approval and is not an exception. | Already how it works. No change. |
| FR-3.08 | **IN_STOCK → RETIRED is now allowed** (a unit condemned or found defective before issue). | **New gap:** the back end refuses it (`UnitStatusServiceImpl.ALLOWED_STATUS`), and so does the Master Ledger and its test. |
| FR-3.27 | "Recorded use" = any issuance, turnover, incident, work order **or QR scan** logged for the unit. | **Partial:** issuance, turnover and incident count; reconciliation scans are not written to unit history, so a QR scan does not count. |
| FR-4.08 | A lot-tracked item creates **one lot** with the typed quantity and no QR codes. | Part of the missing intake. |
| FR-4.09 | Manual form also when **the monthly AI usage cap set by the Property Office** is reached. SDD: `ai_monthly_cap` in policy settings (a peso amount, "[₱ monthly AI cap]"); `503 AI_CAP_REACHED`. | **New gap:** no `ai_monthly_cap` column, policy field or settings field. |
| SDD endpoints | New design endpoints: `POST /issuances`, `GET /units/{assetId}/qr`, `POST /qr-sheets` (label PDFs), `GET /deliveries`, `POST /intake/suggest`, `POST /intake`. | None exist. The code's other endpoint names follow `API-CONTRACT.md`, not the SDD (e.g. `/reconciliation-sessions` vs `/reconciliations`). |

NFR targets are unchanged.

**Code checked:** the working tree on `test/real-backend-ui`. It includes the unmerged branches `docs/gap-report`, `fix/openpdf-java17`, `fix/pr-download-test`, `fix/pr-time-zone`, `fix/slot-lab-link` and `fix/login-lab-id`. Where a fix exists only on one of those branches, the table says so.

**Status values:**
- **Done**: built in both back end and front end, as the SDD describes.
- **Backend missing / Frontend missing / Both missing**: that side has no implementation.
- **Partial**: some of it is built; the "What's missing" column says what isn't.
- "Local" means a screen that saves only in browser memory, so the data is lost on reload.

**Paths are shortened:**
- `BE` = `backend/src/main/java/edu/cit/eduasset/`
- `FE` = `frontend/src/`

## Status by requirement

### Module 1: Consumable demand forecasting and variance

| Req ID | Requirement (short) | SDD ref | Backend status + file | Frontend status + file | What's missing | Related TC |
|---|---|---|---|---|---|---|
| FR-1.01 | Lab submits a supply requisition | CD 5/A2, SD 6 | Done: `BE demand/requisition/RequisitionController` (`POST /requisitions`) | Done: `FE screens/LabRequisition.tsx` | — | TC-01 |
| FR-1.02 | Record consumption on issue: unit scan, or quantity issued from a lot (v1.0) | CD 5/A2; SDD `POST /issuances` | Done (group 5): `POST /issuances` records LOT_ISSUE or UNIT_ISSUE (`BE lots/LotService`, V5 adds UNIT_ISSUE); turnover and re-issue already recorded | Done (group 5): Lab Inventory issues lots through it | — | TC-03, TC-04, TC-05, TC-29 |
| FR-1.03 | Burn rate (14-day, or 42-day for low volume; seasonal) | CD 5/A2 | Done: `BE demand/forecast/ForecastCalculator`, `ForecastService` | Done: `FE screens/ReorderAlerts.tsx` | — | TC-03, TC-04, TC-05, TC-29 |
| FR-1.04 | Days to depletion; "no recent use" when BR = 0 | CD 5/A2 | Done: `ForecastCalculator` | Done: `ReorderAlerts.tsx` | — | TC-03, TC-04, TC-05, TC-29 |
| FR-1.05 | Custodian configures lead time, buffer and windows | CD 5/A2; v1.0: 14–21 days is a default, not a limit | Done (group 2): lead time accepted 1–365 (`ForecastSettingsRequest`, `V4__srs_v1_rule_changes.sql` widens the `items` CHECK) | Done (group 2): `ReorderAlerts.tsx` accepts 1–365 and shows 14–21 as the default | — | TC-03, TC-04, TC-05, TC-29 |
| FR-1.06 | Restock alert when D ≤ L + S | CD 5/A2 | Done: `ForecastService`, `GET /reorder-alerts` | Done: `ReorderAlerts.tsx` | — | TC-03, TC-04, TC-05, TC-29 |
| FR-1.07 | Pre-generate the PR form | CD 5/A2 | Done: `BE demand/requisition/PurchaseRequisition*`, PDF via OpenPDF. The drafted time prints in Manila time on `fix/pr-time-zone` only. | Done: `ReorderAlerts.tsx` (View / Download PR) | Merge `fix/pr-time-zone` | TC-03, TC-04, TC-05, TC-29 |
| FR-1.08 | Reorder alerts dashboard | CD 5/A2 | Done: `GET /reorder-alerts` | Done: `ReorderAlerts.tsx` | Response time is over target (see NFR-P1) | TC-03, TC-04, TC-05, TC-29 |
| FR-1.09 | Term baseline per lab and item | CD 5/A2 | Done: `db/migration/V2__lab_item_baselines.sql`, `RequisitionService` | Done (shown on the requisition) | — | TC-01, TC-02 |
| FR-1.10 | Pro-rated variance V | SD 6 | Done: `BE demand/requisition/VarianceCalculator` | Done: `LabRequisition.tsx` live preview | — | TC-01, TC-02 |
| FR-1.11 | Auto-process when V ≤ normal band | SD 6 | Done | Done | — | TC-01, TC-02 |
| FR-1.12 | Elevated band needs a justification | SD 6 | Done | Done | — | TC-01, TC-02 |
| FR-1.13 | Abnormal band locks, routes to Custodian, logs a flag | SD 6 | Done: VARIANCE flag via `AuditFlagService` | Done | — | TC-01, TC-02 |
| FR-1.14 | Custodian approves or rejects (reason required) | SD 6 | Done: `POST /requisitions/{id}/approve`, `/reject` | Done: `FE screens/RequisitionReview.tsx` | — | TC-01, TC-02 |
| FR-1.15 | No baseline → manual review | SD 6 | Done | Done | — | TC-01, TC-02 |
| FR-1.16 | Configure variance bands; per-term report of confirmed/rejected flags | CD 5/A2 | Done: `PUT /settings/policy`, `GET /requisitions/term-report` | Partial: bands are editable in `PolicySettingsDialog.tsx` | No screen shows the term report (`term-report` is never called) | TC-01, TC-02 |

### Module 2: 1-to-1 turnover

| Req ID | Requirement (short) | SDD ref | Backend status + file | Frontend status + file | What's missing | Related TC |
|---|---|---|---|---|---|---|
| FR-2.01 | Link each issued 1-to-1 unit to a machine slot | CD 5/A3 | Done: `BE units/UnitStatusServiceImpl.transitionIntoSlot`. The unit also takes the machine's lab and location on `fix/slot-lab-link` only. | Done: `FE screens/LabInventory.tsx`. It reads `/labs/{labId}/inventory` on `fix/slot-lab-link` only. | Merge `fix/slot-lab-link` (incl. `V3` data fix) | TC-06, TC-07, TC-08, TC-09 |
| FR-2.02 | Custodian marks an item "Require 1-to-1 Return" | CD 5/A3 | Done: `PATCH /units/{id}` with `requireOneToOne` writes `items.require_one_to_one` (per item, as the SRS says) | Done: `MasterLedger.tsx` toggle | — (the earlier report wrongly said per unit) | TC-06, TC-07, TC-08, TC-09 |
| FR-2.03 | On replacement, find the IN_USE unit and prompt a scan | SD 7 | Done: `BE turnover/TurnoverService` (`POST /turnovers`) | Done: `FE screens/LabTurnoverScan.tsx` | — | TC-06, TC-07, TC-08, TC-09 |
| FR-2.04 | Release only after RETURNED_EMPTY/PARTIAL or an approved exception | SD 7, State 4 | Done | Done | — | TC-06, TC-07, TC-08, TC-09 |
| FR-2.05 | Valid scan → RETURNED_EMPTY and unlock | SD 7 | Done: `POST /turnovers/{id}/scan` | Done | — | TC-06, TC-07, TC-08, TC-09 |
| FR-2.06 | Wrong unit keeps issuance locked and is logged | SD 7 | Done: 409 SPENT_UNIT_MISMATCH plus an audit entry | Done | — | TC-06, TC-07, TC-08, TC-09 |
| FR-2.07 | Custodian verifies and approves disbursement | SD 7 | Done: `PUT /turnovers/{id}/approve` | Done: `FE screens/TurnoverApproval.tsx` | — | TC-06, TC-07, TC-08, TC-09 |
| FR-2.08 | On approval the new unit is IN_USE in the slot | SD 7 | Done (lab and location link on `fix/slot-lab-link`) | Done | Merge `fix/slot-lab-link` | TC-06, TC-07, TC-08, TC-09 |
| FR-2.09 | Lab inventory shows the IN_USE unit per slot | CD 5/A3 | Done: `GET /labs/{labId}/inventory` | Done on `fix/slot-lab-link` only; on `main` the screen shows the slot as empty | Merge `fix/slot-lab-link` | TC-06, TC-07, TC-08, TC-09 |
| FR-2.10 | Exceptions (first install; defective on arrival → defective unit RETIRED with reason) | SD 7; v1.0 wording | Done (group 2): `POST /turnovers/exceptions` takes `defectiveAssetId` (required for DEFECTIVE_ON_ARRIVAL); approval sets it RETIRED with "defective on arrival" (`TurnoverService.retireDefective`, V4) | Done (group 2): `LabTurnoverScan.tsx` asks for the defective unit (pre-filled when it is in the slot); `TurnoverApproval.tsx` says it will be retired | — | TC-06, TC-07, TC-08, TC-09 |
| FR-2.11 | Partial spool returned and re-issued, never a new unit | SD 7 | Done: `POST /units/{id}/reissue` | Done: `LabInventory.tsx` | — | TC-06, TC-07, TC-08, TC-09 |

### Module 3: Unit registry, maintenance, replacement and integrity

| Req ID | Requirement (short) | SDD ref | Backend status + file | Frontend status + file | What's missing | Related TC |
|---|---|---|---|---|---|---|
| FR-3.01 | One record with a unique asset ID per durable / 1-to-1 unit | CD 5/A4 | Done (group 4): `POST /intake` creates one IN_STOCK unit per quantity, IDs continuing the item pattern (`BE intake/IntakeService`) | Done (group 4): `ReceiveItems.tsx` saves through it | — | TC-10 |
| FR-3.02 | Serial number optional | CD 5/A4 | Done: `PATCH /units/{id}` `serialNumber` | Done: `MasterLedger.tsx` | — | TC-10 |
| FR-3.03 | QR encodes only the asset ID or item URL | CD 5/A4 | Done: `qrPayload = /items/{id}` | Done | — | TC-10 |
| FR-3.04 | Printable labels, "print all" sheet, reprint | CD 5/A4; SDD `GET /units/{assetId}/qr`, `POST /qr-sheets` | Done (group 4): label PDFs, 24 per A4 (`BE units/QrLabelPdfLayout`, `QrSheetController`, ZXing); reprint recorded by `POST /units/{id}/reprint-qr` | Done (group 4): Receive Items "Print all labels (PDF)"; Master Ledger reprint opens the label PDF | — | TC-10 |
| FR-3.05 | Read QR codes through the webcam | CD 5/A4 | n/a | Done: `FE components/QrScannerDialog.tsx` (uses `jsqr`; the matrix names `html5-qrcode`) | Only the library differs from the matrix | TC-10 |
| FR-3.06 | Master ledger with status and health | CD 5/A4 | Done: `GET /units`, `GET /units/{id}` | Done: `MasterLedger.tsx` | — | TC-10 |
| FR-3.07 | Units enter only through a delivery record | CD 5/A4 | Done (group 4): `GET/POST /deliveries` (`BE intake/DeliveryService`); `POST /intake` requires an existing DR/PO (404 otherwise) | Done (group 4): Receive Items lists the server's records and can record a new DR/PO | — | TC-11, TC-12 |
| FR-3.08 | Inventory status machine incl. IN_STOCK → RETIRED (v1.0); reject invalid transitions | State 4 | Done (groups 2–3): IN_STOCK → RETIRED added; `PUT /units/{assetId}/status` (`BE units/UnitStatusChangeService`) saves a ledger change through `UnitStatusService` (409 on an invalid move) | Done (group 3): `MasterLedger.tsx` saves through the endpoint with a required reason | — | TC-11, TC-12 |
| FR-3.09 | Health state; CONDEMNED_BER sets RETIRED | State 4 | Done (groups 3, 7): health via `PUT /units/{id}/status`; CONDEMNED_BER sets RETIRED in one update via the condemnation decision | Partial: no health control on screen yet (the ledger changes inventory status) | Front end still local (RepairBer.tsx): wire to the endpoints | TC-11, TC-12 |
| FR-3.10 | Lab reports a defect/jam/broken item with photo | CD 5/A4 | Done: `BE maintenance/IncidentService` (`POST /incidents`, Supabase Storage) | Done: `FE screens/LabReportIncident.tsx` | — | TC-11, TC-12 |
| FR-3.11 | Recurring defect → NEEDS_MAINTENANCE plus a ticket | CD 5/A4 | Done | Done | — | TC-11, TC-12 |
| FR-3.12 | Show active work orders to WIL users | CD 5/A4 | Done: `GET /work-orders` (lab-scoped) | Done: `FE screens/LabWorkOrders.tsx` | — | TC-11, TC-12 |
| FR-3.13 | Log repair invoices / pending quotes; cumulative cost | CD 5/A4 | Done (group 7): `POST /units/{id}/repairs` logs quotes (`repair_quotes`) and approved repairs (`repair_invoices`), keeps `cumulative_repair_cost` (`BE maintenance/RepairService`) | Local: `FE screens/RepairBer.tsx` | Front end still local (RepairBer.tsx): wire to the endpoints | TC-13, TC-14, TC-29 |
| FR-3.14 | BER ratio against a configurable threshold | CD 5/A4 | Done (group 7): BER = (cumulative + quote) / replacement value × 100 vs `policy.berThresholdPct` | Local: calculated in `RepairBer.tsx` | Front end still local (RepairBer.tsx): wire to the endpoints | TC-13, TC-14, TC-29 |
| FR-3.15 | Repairable and below threshold → UNDER_REPAIR, later back to service | CD 5/A4 | Done (group 7): repairable and below threshold → UNDER_REPAIR; `POST /repairs/{id}/return-to-service` → OPERATIONAL, same ID and history, open work orders closed | Local | Front end still local (RepairBer.tsx): wire to the endpoints | TC-13, TC-14, TC-29 |
| FR-3.16 | Not repairable or ≥ threshold → recommendation only, never auto-condemn | CD 5/A4 | Done (group 7): at/above threshold or not repairable → RECOMMENDED condemnation only; never auto-condemned | Local | Front end still local (RepairBer.tsx): wire to the endpoints | TC-13, TC-14, TC-29 |
| FR-3.17 | Pre-filled condemnation/disposal form | CD 5/A4 | Done (group 7): `GET /condemnations/{id}/pdf` (`CondemnationPdfLayout`): tag, description, serial, location, value, BER, threshold, ledger, decision | Partial: printed from the browser in `RepairBer.tsx` | Front end still local (RepairBer.tsx): wire to the endpoints | TC-13, TC-14, TC-29 |
| FR-3.29 | Custodian approves (CONDEMNED_BER + RETIRED) or overrides with a reason | CD 5/A4 | Done (group 7): `PUT /condemnations/{id}/decision` APPROVE → CONDEMNED_BER + RETIRED; OVERRIDE needs a reason → UNDER_REPAIR, repair approved; audited | Local | Front end still local (RepairBer.tsx): wire to the endpoints | TC-13, TC-14, TC-29 |
| FR-3.18 | Record each replacement (requester, reason, status, old/new, verifier, time) | SD 8 | Done (group 8): `replacements` rows with requester, reason, status, old/new, submitter, verifier, times (`BE replacement/ReplacementService`; `GET /replacements`, `POST /replacements`) | Local: `FE screens/VerifiedReplacement.tsx` (request comes from the seed file) | Front end still local (VerifiedReplacement.tsx): wire to the endpoints | TC-15, TC-16, TC-23 |
| FR-3.19 | Only IN_STOCK, never-issued candidates | SD 8 | Done (group 8): `GET /replacements/candidates?requestId=`: same item, IN_STOCK, never issued, delivered after the request | Local filter in `VerifiedReplacement.tsx` | Front end still local (VerifiedReplacement.tsx): wire to the endpoints | TC-15, TC-16, TC-23 |
| FR-3.20 | On completion the old unit is RETIRED or sent to repair | SD 8 | Done (group 8): on confirm the old unit is RETIRED (out of its slot if needed) or stays UNDER_REPAIR; open work orders closed as replaced | Local | Front end still local (VerifiedReplacement.tsx): wire to the endpoints | TC-15, TC-16, TC-23 |
| FR-3.21 | New unit must be IN_STOCK, never used, delivered after the request | SD 8 | Done (group 8): four rules at `verify-new` and again at `confirm`; 422 `REPLACEMENT_RULE_FAILED` naming each failed rule | Local | Front end still local (VerifiedReplacement.tsx): wire to the endpoints | TC-15, TC-16, TC-23 |
| FR-3.22 | Reject same ID or a used/retired unit and log it | SD 8 | Done (group 8): same ID / used unit refused (422) and logged; `POST /replacements/{id}/reject` records it with a REJECTED_REPLACEMENT flag | Local (flag kept in the browser) | Front end still local (VerifiedReplacement.tsx): wire to the endpoints | TC-15, TC-16, TC-23 |
| FR-3.23 | Photos of old and new plus second-person confirmation | SD 8 | Done (group 8): `submit` needs both photos (Supabase Storage, `replacement_evidence`) and a named SECOND_APPROVER who is not the submitter; only that approver can `confirm` | Partial: the approver's password is checked by the real `/auth/login` (`lib/api.ts verifyCredentials`); everything else is local | Front end still local (VerifiedReplacement.tsx): wire to the endpoints | TC-15, TC-16, TC-23 |
| FR-3.24 | Uneditable audit log of every scan and transaction | CD 5/A4 | Done (group 9): `GET /audit-log` (custodian, paged, filter by record/action/since; `BE audit/AuditLogController`); writes protected by triggers | Done (group 9): dashboard "Recent activity" loads `/audit-log`; unit history in `MasterLedger.tsx` | — | TC-15, TC-16, TC-23 |
| FR-3.25 | Flag duplicate replacement, retired re-scan, older "new" unit, unusual location rate | CD 5/A4 | Done (group 8): DUPLICATE_REPLACEMENT and UNIT_AGE at verify-new (kept even when the rules fail), RETIRED_RESCAN on a retired unit scanned in place of the old one, REJECTED_REPLACEMENT on rejection; LOCATION_RATE nightly | Done: `AuditQueue.tsx` shows all types | — | TC-10, TC-17, TC-18 |
| FR-3.26 | Scheduled reconciliation scans; flag missing/unexpected | CD 5/A4 | Done: `BE recon/ReconciliationService` (`/reconciliation-sessions`, frequency ONCE/WEEKLY/MONTHLY) | Done: `FE screens/Reconciliation.tsx` | Endpoint names differ from the SDD (`/reconciliations`) | TC-10, TC-17, TC-18 |
| FR-3.27 | Dormant flag; "recorded use" = issuance, turnover, incident, work order or QR scan (v1.0) | CD 5/A4 | Done (group 2): `integrity/IntegrityCheckService` also counts reconciliation (QR) scans | Done: `AuditQueue.tsx` Dormant tab | — | TC-10, TC-17, TC-18 |
| FR-3.28 | Low-value consumables as lots, issued by quantity | CD 5/A4; SDD `POST /issuances` | Done (groups 4–5): created by intake; `GET /lots`; `POST /issuances` reduces the lot under a row lock | Done (group 5): Lab Inventory and Master Ledger read `GET /lots`; issue saves to the server | — | TC-10, TC-17, TC-18 |

### Module 4: AI-assisted intake

| Req ID | Requirement (short) | SDD ref | Backend status + file | Frontend status + file | What's missing | Related TC |
|---|---|---|---|---|---|---|
| FR-4.01 | Receive form requires a DR or PO | CD 5/A5 | Done (group 4): `GET /deliveries` | Done (group 4): `ReceiveItems.tsx` step 1 | — | TC-19, TC-20, TC-21 |
| FR-4.02 | One item type per photo | SD 9 | Done (group 6): `POST /intake/suggest` takes one JPEG/PNG photo ≤ 5 MB | Done (group 6): `ReceiveItems.tsx` uploads the photo | — | TC-19, TC-20, TC-21 |
| FR-4.03 | Photo sent from the back end; key never reaches the client | SD 9 | Done (group 6): Gemini called from the server with `x-goog-api-key` from `VISION_AI_API_KEY`; key masked in logs and never returned | Done: the screen only calls `/intake/suggest` | — | TC-19, TC-20, TC-21 |
| FR-4.04 | AI returns only name plus category from a fixed list (JSON) | SD 9 | Done (group 6): JSON schema with the category enum; an answer outside the list returns category null | Done: suggestion shown for confirmation | — | TC-19, TC-20, TC-21 |
| FR-4.05 | Pre-fill the form; staff can edit | SD 9 | Done (groups 4, 6) | Done (group 6): the real suggestion pre-fills the editable form | — | TC-19, TC-20, TC-21 |
| FR-4.06 | Staff type the quantity; never AI-derived | SD 9 | Done (group 4): `POST /intake` requires a typed quantity 1–500 | Done | — | TC-19, TC-20, TC-21 |
| FR-4.07 | Explicit confirmation before saving | SD 9 | Done (group 4): `confirmed` must be true | Done: confirmation checkbox | — | TC-19, TC-20, TC-21 |
| FR-4.08 | Save: one IN_STOCK record per unit with QR sheet, or one lot for a lot-tracked item (v1.0) | SD 9 | Done (group 4): both branches of `POST /intake`; QR sheet via `POST /qr-sheets` | Done (group 4) | — | TC-19, TC-20, TC-21 |
| FR-4.09 | Manual form when the AI fails, is wrong, offline, or the monthly AI cap is reached (v1.0) | SD 9; SDD `ai_monthly_cap`, `503 AI_CAP_REACHED` | Done (group 6): 503 `AI_UNAVAILABLE` (timeout, 429, error, no key) and 503 `AI_CAP_REACHED`; cap = `policy.aiMonthlyCap` (₱, V6) vs requests × `VISION_AI_COST_PER_REQUEST_PHP` | Done (group 6): "Continue manually" with the server's reason; manual save always works. No cap field on the settings screen yet | Cap field in Policy Settings (front end) | TC-19, TC-20, TC-21 |
| FR-4.10 | AI never counts units, reads serials or judges newness | CD 5/A5 | Done (group 6): prompt forbids it and only name/category are read from the answer | Done | — | TC-19, TC-20, TC-21 |

### Non-functional requirements

| Req ID | Requirement (short) | SDD ref | Backend status + file | Frontend status + file | What's missing | Related TC |
|---|---|---|---|---|---|---|
| NFR-U1 | SUS ≥ 75 | §3.5 | n/a | UI kit in place | Survey with real users (not code) | TC-22, TC-26, TC-27, TC-28 |
| NFR-U2 | AI intake faster than manual | SD 9 | Missing (needs FR-4.x) | Simulated | Timed test after the AI is built | TC-22, TC-26, TC-27, TC-28 |
| NFR-U3 | Two role-based portals | §3.5, §6.4 | Done: `@PreAuthorize` and the portal check at login | Done: `FE App.tsx RequireRole`, `components/layout/nav.ts` | — | TC-22, TC-26, TC-27, TC-28 |
| NFR-U4 | AI top-1 accuracy on a labelled WIL photo set | A5, §8 | Missing (needs the AI gateway) | — | Accuracy test harness and photo set | TC-22, TC-26, TC-27, TC-28 |
| NFR-P1 | ≤ 2 s for 95% of requests | §4.4, §7.3 | Improved (group 11): forecast reads compute in memory without writing and share a 60 s cache invalidated by every input change (`demand/forecast/ForecastCache`); recalculate and nightly still persist. Page size default 20, max 100 | — | Re-measure p95 against Supabase (QA TC-24); SDD page size is 50 | TC-24, TC-20 |
| NFR-P2 | ≥ 30 concurrent users | §4.4, §7.3 | Not measured | — | Load test | TC-24, TC-20 |
| NFR-P3 | AI within 10 s, then fallback | SD 9, §5.4 | Done (group 6): 5 s connect / 10 s read timeout, then 503 AI_UNAVAILABLE | Done: falls back to manual | — | TC-24, TC-20 |
| NFR-S1 | Role-based access; lab users cannot approve | §7.1 | Done: Spring Security plus `@PreAuthorize` on each controller | Done: routes and menus by role | — | TC-21, TC-22, TC-23 |
| NFR-S2 | Every entry has a user ID and timestamp | §7.2 | Done: `AuditLogService.record(actor, …)` | — | — | TC-21, TC-22, TC-23 |
| NFR-S3 | Audit log uneditable | §4.4 | Done (groups 1, 12): V1 triggers refuse UPDATE/DELETE/TRUNCATE on `audit_log` and `unit_history` for every role; V7 revokes the Supabase API roles; no write endpoint | — | A separate INSERT/SELECT-only `eduasset_app` login role is not created by migration (creating roles could fail on Supabase and stop the backend); can be added by hand if wanted | TC-21, TC-22, TC-23 |
| NFR-S4 | AI key on the back end only | §6.3, §7.3 | Done (group 6): key read from `VISION_AI_API_KEY` (`backend/.env`, git-ignored); `AiProperties.toString` masks it | Done: no key in `frontend/` | — | TC-21, TC-22, TC-23 |
| NFR-S5 | HTTPS; salted password hashes | §7.1, §7.3 | Partial: BCrypt via `PasswordEncoder` (`BE auth/AuthService`) | — | HTTPS (hosting; runs locally on http) | TC-21, TC-22, TC-23 |
| NFR-R1 | Manual intake always available | SD 9, §5.4 | Done (group 4): manual registration saves through `POST /intake`, which does not depend on the AI | Done: "Register manually" path | — | TC-20, TC-21, TC-23, TC-25, TC-29, TC-30 |
| NFR-R2 | Record-to-physical match rate; every status change audited | §5.3, §7.2 | Done: reconciliation and audited status changes | Done: match-rate table in `Reconciliation.tsx` | — | TC-20, TC-21, TC-23, TC-25, TC-29, TC-30 |
| NFR-R3 | Status rules enforced on the server (409) | State 4, §4.3 | Done: `UnitStatusServiceImpl` | — | — | TC-20, TC-21, TC-23, TC-25, TC-29, TC-30 |
| NFR-R4 | Nightly pg_dump, 30-day retention, monthly restore test | §7.3 | Done (group 13): `config/BackupJob` nightly `pg_dump` (03:00 Manila), 30-day retention, audited; off unless `BACKUP_ENABLED=true`; restore test in `docs/BACKUP.md` | — | Install pg_dump 17+ and switch it on; run the monthly restore test | TC-20, TC-21, TC-23, TC-25, TC-29, TC-30 |
| NFR-R5 | No database pausing during the pilot | §9 | Hosting decision (Supabase plan) | — | Not code | TC-20, TC-21, TC-23, TC-25, TC-29, TC-30 |
| NFR-C1 | Forms carry the Property Office fields | §3.2, §8 | Done (groups 1, 7): PR PDF and condemnation PDF carry the SRS fields | Browser-printed condemnation form | Form names still "[form name]" in the SRS; front end prints the browser copy until wired | TC-20, TC-21, TC-23, TC-25, TC-29, TC-30 |
| NFR-C2 | RA 10173: minimal data, role access, only item photos to the AI | §4.4 | Done (groups 6, 12): minimal account data; role access; only the item photo goes to the AI (group 6); V7 turns on Row Level Security for every table, closing Supabase's public API | — | — | TC-20, TC-21, TC-23, TC-25, TC-29, TC-30 |
| NFR-H1 | Ordinary browser, printer and webcam | §6.3 | PR PDF on the server | Webcam scanning via `jsqr`; labels printed from the browser | Server-side label and condemnation PDFs (SDD) | TC-20, TC-21, TC-23, TC-25, TC-29, TC-30 |

## Summary

86 requirements in total (66 FR, 20 NFR). Updated after build groups 1–13 on `feat/missing-requirements`.

| Status | Count | Requirements |
|---|---|---|
| Done | 57 | All of Module 1 except the items below; all of Module 2; FR-3.01–3.04, 3.06–3.08, 3.10–3.12, 3.24, 3.25, 3.27, 3.28; all of Module 4 except FR-4.09's settings field; NFR-U3, P3, S1, S2, S4, R1–R3, C2 |
| Back end done, screen still local | 13 | FR-3.09, 3.13–3.17, 3.29 (Repair & BER screen); FR-3.18–3.23 (Verified Replacement screen) |
| Partial | 11 | FR-1.08 / NFR-P1 (re-measure p95 after the cache), FR-1.16 (no term-report screen), FR-3.05 (library differs from the matrix), FR-3.26 (endpoint names differ from the SDD), FR-4.09 (no cap field on the settings screen), NFR-S3 (no separate app role), NFR-S5 (HTTPS is hosting), NFR-R4 (switch the backup job on), NFR-C1 (form names still open in the SRS), NFR-H1 |
| Not code (studies, load test or hosting) | 5 | NFR-U1, U2, U4, P2, R5 |

**No requirement is missing on the back end any more.** What remains is front-end wiring (Repair & BER, Verified Replacement, term report, AI cap setting), hosting (HTTPS, Supabase plan), switching on the backup job, and the studies and load test.

## Points to decide before building

1. **Monthly AI cap (FR-4.09): settled by v1.0, except the amount.** It is a Property Office policy value, `ai_monthly_cap`, in **pesos** of AI spend (`aiSpendThisMonth() >= aiMonthlyCap` → `503 AI_CAP_REACHED`). The SDD leaves the default blank ("[₱ monthly AI cap]"). Needed: a default amount, and a cost per request to count spend with. The Gemini free tier costs ₱0, so a request count may be the practical measure.
2. **Endpoint names.** v1.0's SDD still uses names that differ from the code and `API-CONTRACT.md` (`/flags`, `/reconciliations`, `/forecast`, `/purchase-requisitions/{id}/pdf` …). Proposal: new endpoints use the SDD names (`GET /deliveries`, `POST /intake/suggest`, `POST /intake`, `POST /issuances`, `GET /units/{assetId}/qr`, `POST /qr-sheets`, repairs, condemnations, replacements); existing endpoints keep their names; both are recorded in `API-CONTRACT.md`.
3. **Another lab's unit: 403 or 404?** The request says 403. The code returns 404 on purpose (`UnitLedgerService.detail`: lab users cannot probe which asset IDs exist). The SDD's error table lists 403 only for "role not allowed".
4. **Replacement rule failures: 422 or 409?** The SDD says 422; the contract uses 409. Proposal: 422 per the SDD.
5. ~~FR-2.02 per item or per unit~~: already per item (`PATCH /units/{id}` writes `items.require_one_to_one`). Nothing to decide.
6. **The real-backend UI test rewrite** (branch `test/real-backend-ui`, not committed) still needs a run against the backend before `feat/missing-requirements` starts.

## Build plan (dependencies first)

**Database.** The main tables already exist in `V1__init.sql`, including `item_issuances.lot_id` / `quantity` for lot issuance. New migrations:
- `policy_settings.ai_monthly_cap` (FR-4.09), plus a way to count AI spend or requests;
- the `eduasset_app` grants and RLS policies (NFR-S3, NFR-C2).

| # | Group | Requirements | Depends on | Back end | Front end |
|---|---|---|---|---|---|
| 1 | Merge the open fix branches | FR-1.07, 2.01, 2.08, 2.09 | — | `fix/*` branches (build pin, time zone, slot lab link, login lab ID) | Lab Inventory data source |
| 2 | v1.0 rule changes | FR-1.05, 3.08, 2.10, 3.27 | 1 | Lead time: drop the 14–21 limit (keep it as the default). Status machine: add IN_STOCK → RETIRED. Turnover exception: name the defective unit and retire it with "defective on arrival". Dormancy: count reconciliation scans as use. | Reorder Alerts settings dialog; Master Ledger rules and tests; turnover exception form |
| 3 | Unit status endpoint | FR-3.08, 3.09, NFR-R3 | 2 | `PUT /units/{id}/status` over `UnitStatusService` | Master Ledger saves through it |
| 4 | Delivery records, manual intake and QR sheets | FR-3.07, 3.01, 3.04, 4.01, 4.05–4.08, NFR-R1 | 3 | `GET /deliveries`, `POST /intake` (units branch), `GET /units/{assetId}/qr`, `POST /qr-sheets` (PDF) | Receive Items calls the server; manual path saves; label sheet from the server |
| 5 | Lots and issuance | FR-3.28, 1.02, 4.08 (lot branch) | 4 | Lot branch of `POST /intake`, lot list, `POST /issuances` | Lab Inventory lots tab; lot intake |
| 6 | AI gateway (Gemini) and monthly cap | FR-4.02–4.04, 4.09, 4.10, NFR-P3, S4, C2 (photo only), R1 | 4 | Migration for `ai_monthly_cap`; `VisionAiClient` plus `GeminiVisionAiClient` (RestClient, 10 s timeout, JPEG/PNG ≤ 5 MB, category whitelist); `POST /intake/suggest` with `503 AI_UNAVAILABLE` (timeout, 429, error) and `503 AI_CAP_REACHED`; tests with a mocked reply and the 429/timeout fallback | Receive Items uses the real suggestion and falls back to manual; cap field in Policy Settings |
| 7 | Repair, BER and condemnation | FR-3.13–3.17, 3.29, 3.09, NFR-C1 | 3 | `POST /units/{id}/repairs`, return to service, `PUT /condemnations/{id}/decision`, `GET /condemnations/{id}/pdf` | Repair & BER calls the server; dashboard card from real data |
| 8 | Verified replacement and integrity flags | FR-3.18–3.23, 3.25 | 3, 4, 7 | `GET /replacements/candidates`, `POST /replacements/{id}/validate`, `/submit`, `/confirm`, reject; DUPLICATE_REPLACEMENT, UNIT_AGE and REJECTED_REPLACEMENT flags | Verified Replacement calls the server; second approvers from the server |
| 9 | Audit-log feed and term report | FR-3.24, 1.16 | 7, 8 | Read-only audit-log endpoint (custodian) | Dashboard "Recent activity"; term-report view |
| 10 | ~~1-to-1 per item~~ | FR-2.02 | — | Not needed: already stored per item (`items.require_one_to_one`) | — |
| 11 | Performance | NFR-P1 (then P2) | 5 | Stored forecasts on read; 50-row pages | — |
| 12 | Security hardening | NFR-S3, C2 | — | Migration: `eduasset_app` INSERT/SELECT-only on `audit_log`; RLS policies | — |
| 13 | Backups | NFR-R4 | — | Scheduled `pg_dump` with 30-day retention; restore checklist | — |

Not code: NFR-U1, U2, U4 (studies after group 6), P2 (load test after group 11), R5 and HTTPS (hosting).
