# Reconciliation and integrity checks — design

Date: 2026-11-29 · Owner: Dev A · Branch: `be/reconciliation`
Covers: API-CONTRACT §7 (`/reconciliation-sessions`), FR-3.25, FR-3.26, FR-3.27.

## Intent and why

Two of the three remaining integrity features in the custodian's portal. Periodic
reconciliation (FR-3.26) is the only control that answers "is the ledger still true about
this room?" — it catches a unit that walked without any transaction recording it, which no
status transition can catch by construction. The nightly integrity checks (FR-3.25, FR-3.27)
are the passive half of the same job: patterns nobody is looking at get surfaced into the
Audit Queue instead of waiting for someone to notice.

Both feed the one place the custodian already reviews work, `audit_flags`, so no new review
surface is introduced.

## Goals

- `GET`/`POST /reconciliation-sessions`, `POST /{id}/scans`, `POST /{id}/finish` per §7,
  reproducing the frontend's WIL-LAB-3 result exactly: 4 matched, 4 missing, 1 unexpected.
- A nightly job, system actor, that flags dormant units (FR-3.27) and the suspicious patterns
  our own data supports (FR-3.25).
- Every step audited; `CENTRAL_CUSTODIAN` only.
- A documented hook on `AuditFlagService` for each pattern Dev B's replacement flow must raise.

## Non-goals

- The Audit Queue read/review endpoints — already built (`AuditFlagController`).
- `DUPLICATE_REPLACEMENT` and `UNIT_AGE` detection. Both are request-time rules inside the
  replacement flow and belong to Dev B; we supply the hook, not the detection.
- Any schema change. `V1__init.sql` already has `reconciliation_sessions`,
  `reconciliation_scans` and `audit_flags` in the shape this needs.

## Anti-goals

- A reconciliation that mutates units. A missing unit is a *finding*, not a status change: the
  system never decides on its own that an asset is gone. It raises a flag and a human decides.
- Re-scannable or re-finishable sessions. The scan set is the evidence of one walk through one
  room at one time; appending to a finished session would destroy that.

## Constraints

- `reconciliation_scans` has `UNIQUE (session_id, asset_id)` and `asset_id` is deliberately
  **not** a foreign key — unknown IDs must be storable as "unexpected".
- `audit_flags.id` is `varchar(32)`, so flag IDs are undashed UUIDs (existing
  `AuditFlagServiceImpl` behaviour).
- `AuditFlagService.create` is already idempotent on *(type, entityId)* among **open** flags.
  This is what gives us "no duplicate flag for a unit that already has an open one" for free,
  and it dictates the choice of `entityId` below.
- The seed already contains an **open** `RECONCILIATION` flag `f10` with
  `entityId = "WIL-LAB-3"`, and open `DORMANT` flags for `WIL-3DP-001` and `LAM-0001`.
- `units.lab_id` is populated by `DevSeedLoader.resolveLabId` from the location text, so
  `lab_id = 'WIL-LAB-3'` is a usable room key against the seed.

## Approaches considered

**1. Compare in SQL, one query per finish.** A `FULL OUTER JOIN` between the expected units and
the session's scans, returning each asset ID tagged matched/missing/unexpected.
Trades off: fewest round trips, but the comparison — the part a reviewer most wants to read —
ends up inside a string, and it cannot reuse `UnitQueryService`.

**2. Compare in the service over two reads. ← chosen**
`UnitQueryService.expectedInRoom(roomId)` and `ReconciliationScanRepository.findBySessionId(id)`,
set-differenced in Java. Trades off: two queries instead of one, for a comparison that reads as
the three lines of set arithmetic it actually is, and expected-unit membership stays defined in
one place that turnover and the ledger can also call.

**3. Compute the result at scan time, incrementally.** Keep running counts on the session row.
Rejected: a unit can be moved between the first scan and the finish, so the counts would be a
mix of two moments; and the frontend already recomputes on every scan from the full lists.

For the integrity checks the only real fork was where `LOCATION_RATE` lives — a request-time
rule in Dev B's replacement flow, or a nightly aggregate over `replacements`. Chosen: the
nightly job. It is a reporting query over rows that already exist and are already seeded, and
a per-lab rate is not something the person filling in one replacement form can see.

## Decisions

### Expected units in a room

```
items.category = 'DURABLE' AND units.lab_id = :roomId AND units.inventory_status <> 'RETIRED'
```

`DURABLE` only, matching `src/screens/Reconciliation.tsx`. This is what makes WIL-LAB-3 come to
8 and not 9: `TNR-WIL-2026-001` is a CONSUMABLE sitting in that lab. Consumables live in machine
slots and are reconciled by turnover, not by walking the room. `RETIRED` is excluded because a
retired unit is *expected to be absent*, so counting it as missing would flag every write-off
forever.

New method `UnitQueryService.expectedInRoom(String roomId)` returning `List<UnitSnapshot>`.

### One flag per discrepancy, keyed on the asset

`type = RECONCILIATION`, `entityId =` **the discrepancy's asset ID**, severity `MEDIUM`.

The contract says one flag per discrepancy. Keying on the room instead would collide with the
idempotency in `create()`: the seeded open room-level flag `f10` would be returned and nothing
new would be written. Keying on the asset also makes the second walk of the same room idempotent
per unit, which is the behaviour you want — a unit still missing next week does not accumulate
flags.

The session row keeps the room-level summary (`matched_count`, `missing_count`,
`unexpected_count`), so nothing is lost.

### "Recorded use" for dormancy

The greatest of three, per unit:

```
GREATEST( units.last_activity_at,
          MAX(item_issuances.issued_at WHERE asset_id = u.asset_id),
          MAX(unit_history.at          WHERE asset_id = u.asset_id) )
```

falling back to `units.created_at` when all three are null.

Why all three: `last_activity_at` is the column the schema comment nominates for this check and
`UnitStatusService` stamps it on every transition, but it is null for every seeded row, so alone
it would report the entire seed as dormant. `item_issuances` is the actual record of a unit being
put to work. `unit_history` catches activity that changed nothing about inventory — a serial
number correction, a repair return — which is still evidence somebody had hands on the asset.
`created_at` as the floor stops a unit that was intaken yesterday from being reported dormant on
day one.

Scope: `health_state = 'OPERATIONAL'` and `inventory_status <> 'RETIRED'`. Threshold:
`policy_settings.dormant_days`, read per run so a policy change takes effect the next night.

Consequence on a fresh seed: every row's `created_at` is seed time, so the job flags nothing,
and the Audit Queue's dormant tab is the two seeded flags. That is correct rather than
convenient — the seed carries no usage history to be dormant *against*.

### Suspicious patterns: ours vs Dev B's

| Flag | Built now | Where |
|---|---|---|
| `RETIRED_RESCAN` | yes | `POST /{id}/scans`, when the scanned unit is `RETIRED` or `CONDEMNED_BER` |
| `LOCATION_RATE` | yes | nightly job, aggregate over `replacements` |
| `DUPLICATE_REPLACEMENT` | no | Javadoc hook — needs the draft request being created |
| `UNIT_AGE` | no | Javadoc hook — seed `f8` defines it relationally (new unit older than the one it replaces), so it needs both IDs from the replacement |

`LOCATION_RATE` rule: a lab is flagged when its completed replacements in the last
`policy.forecast_window_days` are at least `LOCATION_RATE_MULTIPLE` (2.0) times the median of the
other labs' counts, and it has at least `LOCATION_RATE_MIN_REPLACEMENTS` (3) of its own in that
window. The floor is there so one replacement in a quiet period is not a 2x outlier against
peers who did none.

**Both numbers are assumptions, not requirements.** Neither the SRS nor the SDD states a
peer-comparison rule; seed flag `f9` only describes "about 4x as often" narratively. They are
named constants with a comment saying so, and they are listed as open questions in
`docs/BACKEND-PLAN.md` to confirm with WIL.

### Session lifecycle

`SCHEDULED` -> (first scan) `IN_PROGRESS` -> (finish) `FINISHED`.

- `nextScanAt`: `ONCE` -> null, `WEEKLY` -> now + 7 days, `MONTHLY` -> now + 1 month, from `AppClock`.
- Scanning a `FINISHED` session -> `409 SESSION_FINISHED`.
- Finishing a `FINISHED` session -> `409 SESSION_FINISHED`.
- A duplicate asset ID in a session -> `409 DUPLICATE_SCAN`, checked before the insert so the
  message names the asset rather than surfacing as a constraint violation.
- Unknown asset IDs are accepted, recorded, and come back as unexpected at finish.

### Left to the builder

- Package layout under `edu.cit.eduasset.recon` and DTO field naming beyond what §7 pins.
- Whether the nightly job runs the two checks in one transaction or one each (one each: a
  failure in the rate aggregate must not lose the dormancy flags).
- Cron hour, as long as it is outside lab hours and not 01:30, which `ForecastRefreshJob` holds.
