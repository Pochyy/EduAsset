# EduAsset demo runbook — capstone panel, 15 December 2026

Prepared on `chore/demo-prep`. Every record ID below was read from the **live Supabase database on
15 December 2026** at around 14:40 (+08:00), not from `docs/SEED-DATA.json`. The database holds extra
records from QA, so these IDs supersede the seed file.

Verification behind this runbook: backend `mvnw.cmd -B test` **492 tests, 0 failures**; frontend
`npm run build` **passes**; `npx vitest run` against the live backend **59 passed, 1 failed, 10
skipped**; 31 live API checks **all PASS**. See `docs/SYSTEM-STATUS.md` section F for history.

> **About that one failing test.** `tc10-11-units` → *"a lot shows the server's quantity"* asserts
> `expected 34 to be 4`. It is a **test-side string bug, not an app defect, and nothing to do with the
> demo.** The test reads a row's `textContent`, where the location cell `"WIL Lab 3"` runs straight
> into the quantity cell `"4 ream on hand"`, giving `"WIL Lab 34 ream on hand"`; its regex then reads
> **34**. It only bites because QA created `LOT-STICKER_CAT-2026-001` **inside a lab** — every other
> lot sits in "Property storeroom", where the text cannot collide. The screen itself renders
> **4 ream on hand** correctly. Confirmed pre-existing: it fails identically with today's `lab.ts`
> change reverted. Do not try to "fix" it before the demo.

> **Read "Before you start" first.** One environment variable on this machine must be correct or
> every photo upload fails mid-demo.

---

## 1. Before you start

### 1.1 The one environment fix

This machine had an OS environment variable `SUPABASE_BUCKET=eduasset-files` (hyphen). The correct
bucket is `eduasset_files` (underscore). A real environment variable overrides `backend/.env`, so the
backend asked Supabase for a bucket that does not exist and every photo upload failed with
**"Photo storage is unavailable"** (`503 STORAGE_UNAVAILABLE`; Supabase answers `Bucket not found`).

That breaks **step 7 (incident photo)** and **step 8 (replacement photos)** — both require a photo.

It has been corrected permanently with `setx`, but `setx` only affects **new** terminals. In the
terminal you start the backend from, confirm it:

```powershell
$env:SUPABASE_BUCKET          # must print: eduasset_files
```

If it prints anything else, or nothing, set it in that terminal before starting:

```powershell
$env:SUPABASE_BUCKET = "eduasset_files"
```

### 1.2 Two more variables that disagree with `backend/.env`

Harmless today, listed so nobody "fixes" the wrong one:

| Variable | Situation | What to do |
|---|---|---|
| `SEED_USER_PASSWORD` | The OS variable differs from `backend/.env`. The accounts in the database were hashed from the **`backend/.env`** value, so that is the password that works. | Nothing. Use the `backend/.env` value to sign in. |
| `JWT_SECRET` | The OS variable differs from `backend/.env`. | Nothing. Do not change it mid-demo; tokens issued under one value will not validate under the other and everyone gets signed out. |

### 1.3 Start-up checklist

Two terminals.

**Terminal 1 — backend** (give it ~30 s):

```powershell
cd C:\Users\Prince\Portfolio\EduAsset\backend
$env:SUPABASE_BUCKET = "eduasset_files"
$env:SPRING_PROFILES_ACTIVE = "dev"
.\mvnw.cmd spring-boot:run
```

"Ready" is these five lines:

```
o.f.core.internal.command.DbMigrate : Current version of schema "public": 7
o.f.core.internal.command.DbMigrate : Schema "public" is up to date. No migration necessary.
o.s.b.w.embedded.tomcat.TomcatWebServer : Tomcat started on port 8080 (http) with context path '/api'
edu.cit.eduasset.EduAssetApplication : Started EduAssetApplication in 25.2 seconds
e.c.eduasset.config.seed.DevSeedLoader : Seed data already loaded (5 users). Skipping.
```

The last line matters: it proves the dev profile did **not** reseed the shared database. If you ever
see `Loading seed data from ...` against Supabase, stop — you are pointed at an empty database.

**Terminal 2 — frontend**:

```powershell
cd C:\Users\Prince\Portfolio\EduAsset\frontend
npm run dev
```

"Ready" is `VITE v8.x ready in ... ms` and `Local: http://localhost:5173/`.

| What | URL |
|---|---|
| App (both portals) | http://localhost:5173 |
| Backend API base | http://localhost:8080/api |
| CORS allows | `http://localhost:5173` only |

**30-second smoke check before you present**: sign in as the custodian, open **Reorder Alerts** and
confirm four red alert rows, then open **Master Ledger** and confirm 57 units. If both render, the
database, the API and the token are all good.

### 1.4 Two-window note

Run the demo in **two browser windows side by side**, because each portal keeps its own session and
signing into one in the same window signs you out of the other:

- **Window A — normal window → Central portal.** Stays signed in as `custodian@cit.edu` all demo.
- **Window B — Incognito window → Lab portal.** Stays signed in as `lab.assistant@cit.edu`.

Sign both in *before* the panel is watching. Step 8 needs `inventory.staff@cit.edu` to enter their
password inside Window A — that is by design (the two-person rule), not a third window.

---

## 2. Accounts

Emails and portals only. **The password is in `backend/.env` as `SEED_USER_PASSWORD`. It is not
written in this document, and must not be shown on screen or read aloud.**

| Email | Portal | Role | Lab |
|---|---|---|---|
| `custodian@cit.edu` | Central | Property Custodian (`CENTRAL_CUSTODIAN`) | – |
| `inventory.staff@cit.edu` | Central | Inventory Staff A (`SECOND_APPROVER`) | – |
| `lab.assistant@cit.edu` | Lab | Lab Assistant (`LAB_ASSISTANT`) | WIL-LAB-3 |
| `lab.manager@cit.edu` | Lab | WIL Lab Manager (`LAB_MANAGER`) | WIL-LAB-1 |

All four accounts share the same password. `technician@cit.edu` has no portal and cannot sign in.

---

## 3. The demo records (read live, 15 Dec 2026)

Keep this table open in a second tab. Every step below refers to it.

| # | For | Record | State today |
|---|---|---|---|
| 1 | Intake | delivery **DR-118** (18 Nov 2026) · or **DR-0001** (15 Dec 2026, "Tindahan") | both exist |
| 2a | Requisition → NORMAL | item **TNR**, quantity **1** | E = 5.00, V = **+20%** → PROCESSED |
| 2b | Requisition → ABNORMAL | item **TNR**, quantity **3** | V = **+60%** → LOCKED + VARIANCE flag |
| 3 | Reorder alert + PR | item **TNR**, PR **PR-2026-0003** | stock 2, 7.0 days to depletion |
| 4 | Turnover | slot **PRN01-BLK** on **WIL-PRN-01** | IN_USE: `TNR-WIL-2026-002`, no open turnover |
| 4a | spent unit to scan | **TNR-WIL-2026-002** | IN_USE in PRN01-BLK |
| 4b | wrong unit (mismatch) | **TNR-WIL-2026-001** | RETURNED_EMPTY, same item, same lab |
| 4c | replacement to approve | **TNR-WIL-2026-003** | IN_STOCK, never issued |
| 5a | Incident | **KB-0032** (WIL Lab 3) | IN_USE, OPERATIONAL |
| 5b | BER unit | **WIL-PRN-02** (HP LaserJet Pro, Lab 2) | value ₱32,000, cumulative ₱3,800, WO-0031 open |
| 5c | quote **below** BER | **₱5,000** | → **27.50%** of 50% → repair approved |
| 5d | quote **crossing** BER | **₱13,000** | → **68.13%** → condemnation recommended |
| 5e | condemnation on file | **CD-2026-0019** (WIL-3DP-002) | RECOMMENDED, BER 55.36%, PDF verified |
| 6 | Replacement — rejection | request **RR-0044**, old unit **KB-0031** | **DRAFT**, created for this demo; 0 candidates by design |
| 6a | Replacement — completed | request **RR-0043** | COMPLETED, shown as the evidence of the valid path |
| 7 | Reconciliation room | **WIL-LAB-3**, session **RS-076** | SCHEDULED, 8 expected, 0 scanned |
| 7a | scan these | `WS-0301` `WS-0302` `MON-0031` `MS-0031` `SHR-0003` `KB-0032` | 6 of the 8 |
| 7b | leave unscanned | `KB-0031`, `WIL-PRN-01` | → 2 missing |
| 7c | unexpected ID | **KB-0150** | a durable that lives at a WIL workstation, not Lab 3 |

**The 8 units reconciliation expects in WIL-LAB-3** (durables only — consumables in machine slots are
reconciled by turnover, not by a room walk): `KB-0031`, `KB-0032`, `MON-0031`, `MS-0031`, `SHR-0003`,
`WIL-PRN-01`, `WS-0301`, `WS-0302`.

### Arithmetic you may be asked to show

**Requisition (FR-1.10).** WIL-LAB-3, item TNR, term `TERM-2026-S1` (started 19 Sep 2026), **week 10
of 16**, H_base = 8, consumption already recorded this term = 5.

```
E   = H_base x weeksElapsed / weeksInTerm = 8 x 10 / 16 = 5.00
C_t = 5 + quantity
V   = (C_t - E) / E x 100
qty 1 -> C_t = 6  -> V = +20%  -> NORMAL   (<= 25%) -> PROCESSED
qty 2 -> C_t = 7  -> V = +40%  -> ELEVATED (needs a justification)
qty 3 -> C_t = 8  -> V = +60%  -> ABNORMAL (>= 50%) -> LOCKED + flag
```

Bands come from the live policy: normal ≤ 25%, lock ≥ 50%, BER threshold 50%.

**BER (FR-3.14).** WIL-PRN-02: replacement value ₱32,000, cumulative repair cost ₱3,800.

```
BER = (cumulative + quote) / replacement value x 100
P5,000  -> (3,800 + 5,000)  / 32,000 = 27.50%  -> below 50% -> repair approved
P12,200 -> exactly 50.00%                      -> at the threshold -> recommended
P13,000 -> (8,800 + 13,000) / 32,000 = 68.13%  -> recommended
```

The ₱13,000 figure assumes you ran the ₱5,000 quote first, which raises the cumulative to ₱8,800. If
you skip straight to ₱13,000, it is (3,800 + 13,000) / 32,000 = **52.50%** — still over the threshold,
so the step works either way.

---

## 4. Demo script

Each step: **window · account · screen · what to do · what the panel should see · FR numbers**.

---

### Step 1 — Intake with AI suggestion (Module 4)

**Window A · custodian@cit.edu · Central → Receive New Items**

1. In **Delivery record**, choose **DR-118**.
2. Click **Upload photo** and pick a photo of a keyboard. (`docs/` has none; use a phone photo or
   any keyboard image on the machine.)
3. Wait for the suggestion. The AI fills **Name = "Keyboard"** and **Category = DURABLE_PERIPHERAL**.
4. Say out loud: *the photo went to our server, never to the browser; the AI key never leaves the
   backend, and the AI returned only a name and a category.*
5. Type **Quantity = 2** yourself. Point out the AI never supplies a quantity.
6. Edit the name to something of your own, to show the suggestion is editable.
7. Click **Save**, then **confirm** in the dialog.
8. Click **Print labels**.

**The panel should see:** a name and category appear by themselves; a quantity that only a human
typed; an explicit confirmation step; then two new `IN_STOCK` keyboard units with fresh asset IDs
continuing the `KB-####` sequence, and a 24-per-A4 QR label sheet.

**Proves:** FR-4.01 (DR required), FR-4.02, FR-4.03 (key stays server-side), FR-4.04, FR-4.05
(editable), FR-4.06 (quantity typed), FR-4.07 (explicit confirmation), FR-4.08 (one unit per
quantity + labels), FR-4.10 (AI never counts), NFR-S4.

> Verified live today: one real call to `POST /intake/suggest` returned
> `{"suggestedName":"Keyboard","suggestedCategory":"DURABLE_PERIPHERAL","model":"gemini-3.5-flash-lite"}`.
> The monthly cap is ₱500 and has plenty of room.

**If the AI is slow or down**, see §6.

---

### Step 2 — Master Ledger and QR codes (3a)

**Window A · custodian@cit.edu · Central → Master Ledger**

1. Show the list: **57 units**, each with inventory status and health state.
2. Search for **`TNR-WIL-2026-002`**. Show it is `IN_USE`, in slot `PRN01-BLK` on `WIL-PRN-01`.
3. Click **Reprint QR** on it. A one-label PDF opens.
4. Point at the QR payload: **`/items/TNR-WIL-2026-002`** — *the asset ID only, never the status.
   The database decides status, so a printed label can never go stale.*
5. Open any durable and show **Require 1-to-1 Return** on the item.

**The panel should see:** one ledger for every unit; a printable label; and the explanation that the
QR is just an identifier.

**Proves:** FR-3.01, FR-3.03, FR-3.04, FR-3.06, FR-2.02, FR-3.08.

> PDF verified live: 4,052 bytes, `%PDF` header.

---

### Step 3 — Lab requisition: normal, then locked

**Window B · lab.assistant@cit.edu · Lab → Supply Requisition**

**3a — the normal case**

1. Item: **HP LaserJet Toner W9004MC (TNR)**. Quantity: **1**.
2. Before submitting, read the on-screen preview: expected volume **5.00**, week **10 of 16**.
3. **Submit.**

**The panel should see:** variance **+20%**, band **NORMAL**, status **PROCESSED** — processed on the
spot, no human in the loop.

**3b — the locked case**

4. Same item **TNR**, quantity **3**. **Submit.**

**The panel should see:** variance **+60%**, band **ABNORMAL**, status **LOCKED**, and a message that
it has gone to the Custodian. Note the new requisition ID (it will be `RQ-10xx`) — you need it in
step 4.

5. Say: *the lab cannot unlock this. The server computed the variance and the server locked it.*

**Proves:** FR-1.01, FR-1.09 (H_base), FR-1.10 (pro-rated V), FR-1.11 (auto-process), FR-1.13
(lock + queue + flag), NFR-R3 (rules on the server).

> Optional, if asked about the middle band: quantity **2** gives **+40% ELEVATED** and the screen
> will refuse to submit until you type a justification (FR-1.12).

---

### Step 4 — Custodian review and the term report (1b)

**Window A · custodian@cit.edu · Central → Requisition Review**

1. The queue shows the requisition you just locked, plus **RQ-1021** (WIL Lab 3, bond paper,
   **+700%**, still LOCKED from QA).
2. Open **RQ-1021**. Show the figures: requested **10 reams** against expected **1.25**
   (H_base 2, week 10 of 16).
3. Open the requisition from step 3b and click **Approve** — or **Reject** and type a reason of at
   least 10 characters, e.g. `Stock on hand covers this term; resubmit in January.`
4. Switch the term selector to **TERM-2026-S1** and open the **term report**.

**The panel should see:** the decision recorded with the actor and a reason, and a per-term report
that reads **flagged 8 · confirmed 3 · rejected 3 · pending 2** (plus whatever you just decided).
The three sub-counts always sum to `flagged`.

**Proves:** FR-1.14 (approve/reject with reason, audited), FR-1.16 (configurable bands, per-term
flagged report), NFR-S2 (every action tied to an account).

---

### Step 5 — Reorder alert and the Purchase Requisition form (1a)

**Window A · custodian@cit.edu · Central → Reorder Alerts**

1. Four items are in alert. Open **HP LaserJet Toner W9004MC (TNR)** — the sharpest one:

   | Field | Value |
   |---|---|
   | Stock | 2 |
   | Burn rate | 0.29 /day (14-day window) |
   | Days to depletion | **7.0** |
   | Lead time + buffer | 21 + 7 = **28 days trigger** |
   | Status | ALERT_PR_DRAFTED |

2. Say: *depletion in 7 days against a 28-day trigger, so the system has already drafted the form.*
3. Click **Print PR**. **PR-2026-0003** opens as a PDF.
4. Show the form fields: PR number, item, requesting unit, current stock, burn rate and basis,
   days to depletion, projected demand, requested quantity.
5. Optionally click **Recalculate** and show the figures are recomputed server-side.

**The panel should see:** a forecast that explains itself, and a Property-Office-shaped form that was
pre-filled without anyone typing it.

**Proves:** FR-1.03 (BR = max of window and season), FR-1.04, FR-1.05, FR-1.06 (alert when D ≤ L+S),
FR-1.07 (pre-generated PR), FR-1.08 (dashboard), NFR-C1.

> PDF verified live: 2,459 bytes, `%PDF` header. The other three alerts are A4/`PR-2026-0001`,
> CTN/`PR-2026-0002`, PLA/`PR-2026-0004` if you want a second example.

---

### Step 6 — 1-to-1 turnover: wrong scan, right scan, approval, inventory (Module 2)

This is the strongest sequence in the demo. Do all four parts.

**6a — request · Window B · lab.assistant@cit.edu · Lab → Turnover Scan**

1. Choose machine **WIL-PRN-01**, slot **PRN01-BLK (Black)**.
2. The screen shows the unit in the slot: **`TNR-WIL-2026-002`**, `IN_USE`.
3. Enter the new unit **`TNR-WIL-2026-003`** and **request the turnover**.

**The panel should see:** status **AWAITING_SCAN**, and that no new toner is released yet.

**6b — the wrong scan**

4. In the scan box type **`TNR-WIL-2026-001`** (the wrong cartridge — an older spent one from the
   same lab) and scan.

**The panel should see:** a refusal — **`409 SPENT_UNIT_MISMATCH`**. The issuance **stays locked**,
and the attempt is written to the audit log with who scanned it and when.

5. Say: *this is the control. Without the matching spent unit, nothing is released, and the failed
   attempt is evidence, not a silent retry.*

**6c — the right scan**

6. Scan **`TNR-WIL-2026-002`**, return condition **EMPTY**.

**The panel should see:** `TNR-WIL-2026-002` → **RETURNED_EMPTY**, its slot cleared, turnover →
**READY_TO_APPROVE**. Still nothing released — a lab cannot release stock to itself.

**6d — custodian approves · Window A · custodian@cit.edu · Central → Turnover Approval**

7. Find the turnover for `WIL-PRN-01 / PRN01-BLK` and **Approve**.

**The panel should see:** `TNR-WIL-2026-003` becomes **IN_USE** in slot `PRN01-BLK`, and the release
is logged against the lab it went to.

**6e — the lab's own view · Window B · Lab → Lab Inventory**

8. Show `WIL-PRN-01` with **Black = `TNR-WIL-2026-003`** and **Drum = `DRM-WIL-2026-005`**.

**Proves:** FR-2.01 (≤ 1 IN_USE per slot), FR-2.03, FR-2.04 (release only after a return),
FR-2.05 (valid scan → RETURNED_EMPTY), FR-2.06 (wrong unit keeps the lock and is logged),
FR-2.07, FR-2.08, FR-2.09 (lab inventory from the server), NFR-S1.

> If asked about partial spools (FR-2.11): WIL Lab 1 has `DEMO-PLA-002` and `DEMO-PLA-003` sitting in
> **RETURNED_PARTIAL** with no slot, waiting to be re-issued. Turnovers **TO-008** and **TO-009** are
> READY_TO_APPROVE there, and **TO-005** is a DEFECTIVE_ON_ARRIVAL exception awaiting approval
> (FR-2.10) — all visible in the custodian's Turnover Approval queue.

---

### Step 7 — Incident, repair quotes either side of BER, condemnation (3b)

**7a — report the defect · Window B · lab.assistant@cit.edu · Lab → Report Incident**

1. Asset ID: **`KB-0032`**. Type: **Jam**. Tick **recurring defect**.
2. Description: `Keys stick and repeat; third time this month.`
3. **Upload a photo** (required). Submit, then confirm.

**The panel should see:** `KB-0032` → **NEEDS_MAINTENANCE** and a service ticket **WO-00xx**
dispatched automatically.

4. Open **Lab → Work Orders** and show the new ticket as **TICKET_DISPATCHED**.

**Proves:** FR-3.10 (defect with QR, photo, reason), FR-3.11 (recurring → NEEDS_MAINTENANCE +
ticket), FR-3.12.

> This permanently moves `KB-0032` to NEEDS_MAINTENANCE. If you want to rehearse without changing a
> working device, use **`KB-0031`**, which is already NEEDS_MAINTENANCE with open **WO-0033**.

**7b — a quote below the threshold · Window A · Central → Repair & BER**

5. Select **`WIL-PRN-02`** (HP LaserJet Pro, WIL Lab 2). Show its ledger: **₱3,800** cumulative
   against a **₱32,000** replacement value, with **WO-0031** open.
6. Log a quote: amount **₱5,000**, **repairable = yes**.

**The panel should see:** **BER 27.50%**, under the 50% threshold → **repair approved**, unit
**UNDER_REPAIR**, and **WO-0031** moves to **QUOTE_RECEIVED**.

**7c — a quote that crosses the threshold**

7. Log a second quote on the same unit: amount **₱13,000**, **repairable = yes**.

**The panel should see:** **BER 68.13%** → **no repair**. The system creates a **RECOMMENDED**
condemnation with a form number, and the work order moves to **AWAITING_DECISION**.

8. Say the line that matters: ***the system never condemns anything by itself. It recommends. A
   person decides.***

**7d — the form and the decision**

9. Open the condemnation and click the **condemnation form** PDF. (If the new one is awkward to find,
   **CD-2026-0019** on `WIL-3DP-002` is already RECOMMENDED at **BER 55.36%** and its PDF is
   verified.) Show property tag, description, serial, location, replacement value, BER % and the
   maintenance expense ledger.
10. Click **Override**, reason: `Repair is feasible and a replacement printer is not funded this term.`

**The panel should see:** the recommendation becomes **OVERRIDDEN**, the unit goes back to
**UNDER_REPAIR**, and the decision is stored with the custodian's name, reason and timestamp.

**Proves:** FR-3.13 (quotes, cumulative cost), FR-3.14 (BER vs threshold), FR-3.15 (below →
UNDER_REPAIR), FR-3.16 (recommend, never auto-condemn), FR-3.17 (pre-filled form), FR-3.29
(approve or override), FR-3.09, NFR-C1.

> **Choose Override, not Approve**, unless you mean it: **Approve** sets the unit `CONDEMNED_BER` and
> `RETIRED` for good, and it can never be issued again.
> Condemnation PDF verified live: 2,461 bytes, `%PDF` header.

---

### Step 8 — Verified replacement: a rejection, then the two-person rule (3c)

> ### Read this before you rehearse step 8
>
> **The rejection half works; the valid half cannot be staged on any single day.**
>
> There was no open replacement request at all — the only one, `RR-0043`, is **COMPLETED**, and every
> replacement action (`scan-old`, `verify-new`, `submit`) requires `DRAFT` or `OLD_UNIT_VERIFIED`, so
> even the rejection demo answered `409 RR-0043 is COMPLETED`. **`RR-0044` was created for this demo**
> through the normal API (`POST /replacements`, old unit `KB-0031`), so **8a below is live**.
>
> **8c, the valid path, is still not demonstrable.** Rule `DELIVERED_AFTER_REQUEST` (FR-3.21) requires
> the new unit's delivery record to be dated **strictly after** the request. `POST /replacements`
> stamps the request with *now* and `POST /deliveries` refuses a future date, so a request raised
> today has **no eligible candidate by construction** — every unit in stock was delivered earlier.
> Confirmed live: `GET /replacements/candidates?requestId=RR-0044` returns `[]`.
>
> That is also why the eight TC-15/16/17 UI tests had been skipping themselves with *"No replacement
> request is open on the server."*
>
> So: **8a live, 8b as the evidence for 8c.** See §5 for the honest answer if the panel pushes on it.

**8a — the rejection, live · Window A · custodian@cit.edu · Central → Verified Replacement**

1. Open request **`RR-0044`** (old unit `KB-0031`, "Keys stick and repeat").
2. Scan the old unit: type a *different* keyboard, e.g. **`KB-0032`**, and **Verify scan**.

**The panel should see:** **`409 OLD_UNIT_MISMATCH`** — *"That is not the unit being replaced. Scan
KB-0031."*

3. Now scan **`KB-0031`** → **SCAN VERIFIED**.
4. In **new unit**, enter **`KB-0031`** — the same unit — and verify.

**The panel should see:** **`422 REPLACEMENT_RULE_FAILED`** with all four rules listed and three
failed by name:
- `NEW_UNUSED` — *previously issued: KB-0031 is IN_USE*
- `DELIVERED_AFTER_REQUEST` — *delivery record predates the request*
- `DIFFERENT_ID` — *same asset ID as the old unit*

5. Try a second one: **`KB-0151`** (IN_STOCK, never issued, but delivered 18 Nov 2026).

**The panel should see:** only **`DELIVERED_AFTER_REQUEST`** fails — *"delivery record predates the
request"* — and a **`UNIT_AGE`** integrity flag is raised, because `KB-0151` was registered in 2023
and would be an *older* unit replacing a newer one.

6. Say: *each rule is named, every refused attempt is logged and flagged, and the request stays open
   for a correct unit.*

**8b — the completed replacement, as evidence**

7. Open **RR-0043** and show the completed record:

   | Field | Value |
   |---|---|
   | Old unit | `KB-0007` → RETIRED, CONDEMNED_BER |
   | New unit | `KB-0150` → IN_USE at the old unit's location |
   | Photos | old and new, both stored |
   | Submitted by | Property Custodian |
   | Second approver | **Inventory Staff A** (`inventory.staff@cit.edu`) |
   | Confirmed | by Inventory Staff A, with their own password |

8. Open **Central → Audit Queue** and show three **REJECTED_REPLACEMENT** flags against `RR-0043`
   (`KB-0007`, `KB-0031`, `KB-0101`) — every refused attempt from the earlier QA run, still kept.
9. Point at the **second approver picker**: it is populated from `GET /users?role=SECOND_APPROVER`,
   it lists only Inventory Staff A, and the custodian **cannot pick themself**.

**8c — the valid path.** Not demonstrable today; see the warning above. The **Candidates** panel on
`RR-0044` will be **empty**, and that is the rule working, not a bug. `RR-0043` in 8b *is* the valid
path, completed end to end with both photos and a second approver's own password — show that record
and say so.

**Proves:** FR-3.18, FR-3.19 (candidates IN_STOCK and never issued), FR-3.20, FR-3.21,
FR-3.22 (reject same/used/retired and log it), FR-3.23 (two photos + a second person),
FR-3.24 (uneditable audit log), FR-3.25.

---

### Step 9 — Reconciliation and the audit queue (3c integrity)

**Window A · custodian@cit.edu · Central → Reconciliation**

1. Open the scheduled session for **WIL Lab 3** — **`RS-076`** (ONCE, SCHEDULED, 8 expected, 0
   scanned). Starting a fresh session is fine too.
2. Scan six of the eight, by typing the IDs:
   `WS-0301`, `WS-0302`, `MON-0031`, `MS-0031`, `SHR-0003`, `KB-0032`.
3. Then scan **`KB-0150`** — a keyboard that belongs at a WIL workstation, not in Lab 3.
4. Click **Finish**.

**The panel should see:** **matched 6 · missing 2 (`KB-0031`, `WIL-PRN-01`) · unexpected 1
(`KB-0150`)**, and one `RECONCILIATION` audit flag raised **per discrepancy**, not one per room.

5. Say: *a scan is idempotent — scanning the same asset twice does not double-count it.*

**Window A · Central → Audit Queue**

6. Show the open flags. They cover every pattern the SRS asks for:

   | Flag type | Live example |
   |---|---|
   | `VARIANCE` | `RQ-1021` — WIL Lab 3 bond paper **+700%** |
   | `RECONCILIATION` | `WS-0302`, `WS-0301`, `WIL-PRN-01`, `KB-0031`… missing from WIL-LAB-3 |
   | `REJECTED_REPLACEMENT` | `KB-0007`, `KB-0031`, `KB-0101` against `RR-0043` |
   | `TURNOVER_EXCEPTION` | `TO-004` FIRST_INSTALL on `PRN01-DRM`; `TO-005` DEFECTIVE_ON_ARRIVAL |
   | `DORMANT` | `WIL-3DP-001` dormant 74 days; `LAM-0001` dormant 63 days |
   | `UNIT_AGE` | `KB-0151` (2023) offered to replace `KB-0007` (2025) |
   | `LOCATION_RATE` | WIL Lab 3 replacing ~4x as often as its peer labs |

7. Review one flag — a note of at least 10 characters, e.g.
   `Checked with the lab; the workstation was moved for maintenance.` Show the reviewer and timestamp.
8. Open **Audit Log** and show it is read-only: **511 entries**, no edit or delete anywhere, and a
   database trigger blocks `UPDATE` and `DELETE` on the table itself.

**Proves:** FR-3.24, FR-3.25 (suspicious patterns), FR-3.26 (scheduled reconciliation,
missing/unexpected), FR-3.27 (dormant, 60-day default), NFR-R2, NFR-S2, NFR-S3 (partly — see §5).

---

### Step 10 — Role access (close with this)

**Window B · lab.assistant@cit.edu (WIL-LAB-3)**

1. In the address bar, go to **http://localhost:5173/central/alerts**.

**The panel should see:** the app refuses — a lab account cannot reach a Central screen at all.

2. Then show the server does the same thing, not just the UI. Verified live today:

   | Attempt | Result |
   |---|---|
   | Lab assistant → `GET /reorder-alerts` | **403 FORBIDDEN** |
   | Lab assistant → `GET /requisitions/term-report` | **403 FORBIDDEN** |
   | Lab assistant → `GET /labs/WIL-LAB-1/inventory` | **403** — *"WIL-LAB-1 is not your lab."* |
   | Lab assistant → `GET /requisitions/RQ-1022` (Lab 1's) | **403** — *"RQ-1022 belongs to another lab."* |
   | Lab assistant → `GET /requisitions/RQ-1021` (its own) | **200** |

3. Say: *the portal is a convenience. The rule is on the server, so hiding a button is not what keeps
   a lab out of another lab's records.*

**Proves:** NFR-S1 (role-based, labs cannot approve), NFR-U3 (two portals), NFR-S2, FR-2.09.

---

## 5. Known gaps and honest answers

Say these plainly if asked. Every one is already written up in `docs/SYSTEM-STATUS.md`.

**"Did you run the SO5 pilot studies?"**
No. Four non-functional requirements need people and a deployed system, and none has been done:
NFR-P2 (concurrent pilot load), NFR-U1 (usability rating by WIL and Property staff), NFR-U2
(AI-assisted intake timed against manual), NFR-U4 (AI category accuracy on a labelled photo set).
TC-24, TC-26, TC-27 and TC-28 are blocked on exactly those. They are study work, not code work: each
needs a hosted build and scheduled time with staff.

**"Are those the real Property Office forms?"**
Not confirmed. The Purchase Requisition and condemnation PDFs carry the field list the SRS specifies,
and both render. But the SRS still names the official CIT Property Office form as `[form name]`, so
the layout has never been checked against the real document. FR-3.17 and NFR-C1 are PARTIAL for that
reason alone — the data is right, the paper may not be. The fix is a half-day once someone hands us
the actual form.

**"Is this hosted? Is it HTTPS?"**
No, and no. Today it runs on this laptop against Supabase. Passwords are BCrypt-hashed and the
storage bucket is private, but **transport is plain HTTP on localhost**, so NFR-S5 is PARTIAL until
it is deployed behind TLS. Nothing in the code blocks that; it is a hosting task.

**"Where do the item names come from?"**
From `docs/SEED-DATA.json`, loaded into the frontend's data context — there is no `GET /items`
endpoint yet. It is consistent today only because the same file seeded the database. Every *unit*,
status, quantity and calculation on screen is live from the server; the **item name strings** are the
one thing that is not. It is a small, known endpoint to add.

**"What happens if this machine dies?"**
A nightly `pg_dump` exists (`BackupJob`) but is **off by default** — it needs `BACKUP_ENABLED=true`
and pg_dump 17+ on the host, and no restore has been rehearsed. NFR-R4 is PARTIAL. The data itself
lives in Supabase, which keeps its own backups, so this is about our own copy, not about losing the
database.

**"Why didn't you show a replacement being completed?"**
Because the rule that protects it also blocks staging one today. FR-3.21 requires the replacement
unit to have been *delivered after the request was raised*, and the API stamps a new request with the
current time while refusing to backdate a delivery. So on any single day, a request created that day
has no eligible unit — the rule is working as specified, and it means the valid path can only be shown
with a request raised before a delivery arrived. `RR-0043` is exactly that case, completed in full
with both photos and the second approver's own confirmation, which is what you are looking at. Worth
saying plainly: this is a demo-staging limitation, not a defect, though it is fair to note the system
gives an operator no way to raise a request dated to when the defect was actually reported.

**If asked about the audit log's guarantee:** the table has a trigger that blocks `UPDATE` and
`DELETE` and there is no mutation endpoint, so nothing in the application can rewrite history. But
the backend connects as the table's owner, which could in principle drop that trigger. A
least-privilege database role is a known, small fix. NFR-S3 is PARTIAL, honestly.

**If asked what is finished:** 13 of 13 transactions work end to end; 75 of 86 requirements are DONE;
7 are PARTIAL (the ones above); 4 are NOT STARTED and all 4 are the pilot studies.

---

## 6. If something breaks mid-demo

**The AI suggestion hangs or errors.** It times out at 10 seconds and the screen offers **manual
registration**. Click it, type the name and category yourself, and carry on — that is FR-4.09 and
NFR-P3 working, not a failure. Say so: *the design assumes the AI will be unavailable sometimes.*
If it returns `AI_CAP_REACHED`, the monthly ₱500 ceiling is spent; same manual path.

**A photo upload says "Photo storage is unavailable."** That is the `SUPABASE_BUCKET` problem in
§1.1. The terminal running the backend has the wrong value. Fix it and restart the backend:

```powershell
$env:SUPABASE_BUCKET = "eduasset_files"
```

Nothing is lost — the incident or replacement is refused before anything is written.

**A screen is blank or stuck.** Reload the tab (F5). The app re-reads everything from the server on
mount, so nothing is cached that a reload will not fix. If it is still blank, the backend has
probably stopped: check Terminal 1 and restart it.

**Supabase is slow or unreachable.** You will see `Cannot reach the EduAsset server` in the UI, or
connection errors in Terminal 1. Supabase's session pooler occasionally drops idle connections; the
pool is small (5) and reconnects by itself. Wait ten seconds and retry the action. If it persists,
restart the backend — the Flyway check on boot tells you immediately whether the database is
reachable (`Current version of schema "public": 7`).

**You are signed out unexpectedly.** Tokens last 8 hours, so this means the backend restarted. Sign
in again in both windows. Do not change `JWT_SECRET` mid-demo (§1.2).

**A write fails with 409.** Read the message — it is almost always a real rule firing
(`INVALID_STATUS_TRANSITION`, `SPENT_UNIT_MISMATCH`, an open condemnation recommendation). That is
the server protecting the ledger. Explain it rather than working around it.

**General rule for the panel:** every refusal in this system is a sentence, not a stack trace. Read
the message out loud. Most of them are the requirement being demonstrated.

---

## 7. What not to do

- Do not run the destructive UI tests (`E2E_DESTRUCTIVE=1`) — they write permanent data.
- Do not reseed, reset or wipe the Supabase database. A dev-profile boot is safe: it skips seeding
  when users already exist, and prints `Seed data already loaded (5 users). Skipping.`
- Do not click **Approve** on a condemnation unless you mean it (it retires the unit for good).
- Do not read the seed password aloud or show `backend/.env` on screen.
