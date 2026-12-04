# DESIGN.md — EduAsset, WildCat Innovation Labs theme

**Status:** approved design (2026-12-04), per the *EduAsset Front-End UI/UX Guide*. It returns the
React app from the neutral grey restyle of 24 November to the WildCat UI/UX prototype. Only the look
changed: layouts, copy, data, routes, validation, state logic and SRS behaviour are unchanged.
Supersedes the SRS §3.3.1 maroon/gold branding; functional requirements are unchanged.

## The world

**WildCat cream, gold & rust.** A cream app background, warm-brown type, a white top bar edged in
gold, a yellow gradient sidebar and a gold logo tile. Amber is the action colour, rust carries links,
figures and the active state, and every page names its module in an uppercase eyebrow above the
title.

The shell carries most of the brand. Screens stay calm: white cards on cream, butter table headers,
semantic colours only for status.

No purple, no gradient text, no glass, no glow, no neobrutalist offset shadows, no stock photos.
The two permitted gradients are the sidebar and the sign-in hero panel.

## Tokens

Declared in `frontend/src/index.css` under `@theme`; use them as Tailwind utilities (`bg-paper`,
`text-rust`, `bg-gold`, …).

| Token | Value | Use |
|---|---|---|
| `paper` | `#FFFCEB` | app background |
| `surface` | `#FFFFFF` | cards, forms, dialogs, top bar |
| `ink` | `#2E2414` | headings and body text |
| `muted` | `#6E604A` | secondary text, labels |
| `warm-muted` | `#7A5600` | sidebar group labels |
| `line` | `#EBDDBF` | borders |
| `line-soft` | `#F7EEDA` | table row dividers |
| `butter` | `#FFF6C4` | table headers, chips, user chip |
| `butter-soft` | `#FFFBE0` | hover tint |
| `butter-line` | `#F5D98C` | info borders |
| `gold` | `#FFC20E` | logo tile, avatar, metric bar, focus ring, count chips |
| `gold-bright` | `#FFDF3A` | top-bar bottom border |
| `amber` | `#F59E0B` | primary buttons, active tab, nav count pills |
| `amber-hover` / `amber-press` | `#E08E00` / `#D97706` | primary hover / pressed; “Asset” in the wordmark |
| `on-amber` | `#2B1A00` | text on amber |
| `rust` | `#B45309` | links, table header text, metric values, secondary buttons, active nav |
| `rust-deep` | `#9A4500` | logo marks, text on gold |
| `eyebrow` | `#B35400` | module label above page titles |
| `success` / `-bg` / `-line` | `#1E6B24` / `#E6F4EA` / `#2E7D32` | success status |
| `warning` / `-bg` / `-line` | `#7A4A00` / `#FFF4D1` / `#E6A100` | warning status |
| `danger` / `-bg` / `-line` | `#B71C1C` / `#FDECEC` / `#C62828` | danger status, destructive buttons |
| `neutral-bg` / `neutral-text` | `#F6EEDC` / `#4F4130` | neutral status, inactive tab counts |

Radii: `rounded-card` 14px, `rounded-control` 10px, `rounded-field` 8px; dialogs 16px.

Semantic green/amber/red are only for status. Text on amber is `on-amber`; text on gold is
`rust-deep`; never white on amber or gold.

## Type

- **Inter** only (SRS).
- Page title (H1): `clamp(22px, 2.4vw, 28px)`, 700, `-0.02em`, `text-wrap: balance`.
- **Eyebrow** above every H1: `.ea-eyebrow` — 12px, 600, uppercase, `0.08em` tracking, `eyebrow`
  colour. Set it with `PageHeader`'s `eyebrow` prop; dialogs use the same class.
- Card title: 16px / 700. Page description: 13px `muted`. Field label: 12px / 600 `muted`.
- Sidebar group label: 11px / 600, uppercase, `0.1em` tracking, `warm-muted`.
- Metric value: 30px / 700 `rust` (prose values 15px `ink`).
- Badge: 11px / 600, `0.02em` tracking.
- Wordmark: “Edu” `ink` + “Asset” `amber-press`, 22px / 800 (40px on the sign-in hero).
- Tabular numerals in tables (`font-variant-numeric: tabular-nums`).

## Shell

- **Top bar** (72px): white, 3px `gold-bright` bottom border, shadow `0 1px 6px rgba(150,110,0,0.12)`.
  - Logo: rounded gold square with the “E” bars and QR dots in `rust-deep`.
  - “PROTOTYPE · SAMPLE DATA” pill: `#FFF3C4` background, `rust-deep` text, 11px / 600, uppercase,
    `0.06em`.
  - Bell: 44px round `butter` button; count badge `gold` with `rust-deep` number.
  - User chip: fully rounded `butter`; 32px round `gold` avatar with `rust-deep` initials.
- **Sidebar** (264px): `linear-gradient(180deg, #FFF7C2 0%, #FFEB70 50%, #FFDF3A 100%)`.
  - Central groups: OVERVIEW · DEMAND · TURNOVER · UNITS & ASSETS · INTAKE (no module numbers; the
    page eyebrow and breadcrumb carry the module). Lab groups: OVERVIEW · SUPPLIES · EQUIPMENT.
  - Items: 14px `#3B2E00`, icons `#5A4400`, 8px radius, 44px tall.
  - Active: white, `rust` text at 700, `rust` icon, `inset 4px 0 0 #B45309` plus
    `0 1px 4px rgba(150,110,0,0.25)`.
  - Counts: `amber` pills (min-width 22px, `2px 7px`, 11px / 700, `on-amber`).
- **Content**: `paper`, max 1200px, 20px section gap, 24–40px page padding.
- **Sign-in**: left panel uses the sidebar gradient, logo subtitle uppercase `rust-deep` with wide
  tracking, short `rust` rule, `rust` bullet dots. Right panel white; title 700; the selected portal
  card has a `rust` border on `butter`.

## Components

Shared primitives live in `frontend/src/components/ui/`; change them, not individual screens.

- **PageHeader**: breadcrumb (first item `muted`, the rest `ink`), optional `eyebrow`, H1,
  description, actions.
- **MetricStrip**: separate white cards, 16px gap, 1px `line`, 14px radius, `18px 20px` padding; a
  32×4px `gold` bar on top; 13px `muted` label; 30px / 700 `rust` value; optional `rust` link at 600.
- **Tabs**: pill filters. Active: `amber` with `on-amber` text and a `gold` / `rust-deep` count chip.
  Inactive: white with a 1px `line` border and a `neutral-bg` / `neutral-text` count chip.
- **Table**: 1px `line` frame, 10px radius; header `butter`; labels 12px / 600 `rust`; cells
  `12px 14px`; `line-soft` row dividers; row hover `butter-soft`; numbers right-aligned.
- **Buttons** (44px min height, 10px radius):
  - Primary: `amber`, `on-amber` text, no border; hover `amber-hover`, pressed `amber-press`.
  - Secondary: white, 1.5px `rust` border, `rust` text.
  - Quiet: `rust` text.
  - Danger: `danger` background, white text.
- **Badge**: pill, `3px 10px`, 11px / 600, `0.02em`; success / warning / danger / neutral tints;
  info = `butter` + `rust`.
- **Card**: white, 1px `line`, 14px radius; title 16px / 700.
- **Inputs / selects**: white, 1px `line`, 8px radius, 44px; gold focus ring.
- **Dialog**: 16px radius, shadow `0 24px 48px rgba(90,55,0,0.25)`, overlay `rgba(60,40,0,0.5)`
  (the Master Ledger drawer uses the same overlay), uppercase eyebrow, title 700.
- **Toast**: tinted surface + 1px semantic border, shadow `rgba(90,55,0,0.18)`.
- **Webcam viewfinder** (Turnover Scan, QR scanner dialog): `#3A2A00` background, 2px `gold`
  border, `amber` corner marks. The QR code itself stays pure black on white so it scans reliably.

### Central Dashboard

- “Needs your action”: M1/M2/M3 module codes and the “N open” total are `butter` pills with `rust`
  text.
- “Durable equipment health”: a 2×2 grid of tiles (dot, large number, label · percent). Colours:
  operational `#2E7D32`, needs maintenance `#E6A100`, under repair `rust`, condemned `muted`.

## Page labels

Every portal screen sets an eyebrow and a module breadcrumb:

| Screen | Eyebrow | Breadcrumb |
|---|---|---|
| Central Dashboard | Overview · WildCat Innovation Labs | Central Portal / Dashboard |
| Reorder Alerts | Module 1 · Predictive consumable demand | Central Portal / Module 1 · Demand / Reorder Alerts |
| Requisition Review | Module 1 · Consumption variance | Central Portal / Module 1 · Demand / Requisition Review |
| Turnover Approval | Module 2 · 1-to-1 turnover accountability | Central Portal / Module 2 · Turnover / Turnover Approval |
| Master Ledger | Module 3 · Unit lifecycle integrity | Central Portal / Module 3 · Units & Assets / Master Ledger |
| Repair & BER | Module 3 · BER decision support & condemnation | Central Portal / Module 3 · Units & Assets / Repair & BER |
| Verified Replacement | Module 3 · Verified replacement | Central Portal / Module 3 · Units & Assets / Replacements |
| Reconciliation | Module 3 · Integrity monitoring | Central Portal / Module 3 · Units & Assets / Reconciliation |
| Audit Queue | Module 3 · Integrity monitoring | Central Portal / Module 3 · Units & Assets / Audit Queue |
| Receive New Items | Module 4 · AI-assisted item intake | Central Portal / Module 4 · Intake / Receive New Items |
| Lab Dashboard | WildCat Innovation Labs · WIL Lab Custodian Portal | WIL Lab Portal / Dashboard |
| Supply Requisition | Module 1 · Digital supply requisition | WIL Lab Portal / Supplies / Supply Requisition |
| Turnover Scan | Module 2 · 1-to-1 turnover | WIL Lab Portal / Supplies / Turnover Scan |
| Report Incident | Module 3 · Incident reporting | WIL Lab Portal / Equipment / Report Incident |
| Lab Inventory | Modules 2 & 3 · Lab inventory | WIL Lab Portal / Equipment / Lab Inventory |
| Work Orders | Module 3 · Work orders | WIL Lab Portal / Equipment / Work Orders |

Eyebrows are written in sentence case in code; CSS renders them uppercase.

## Motion

160ms ease-out; linked cards lift 2px; metric cards tint on hover; dialogs fade/scale in; focus ring
appears immediately. No scroll-triggered fades, no parallax, no looping decoration. Reduced motion
leaves everything visible.

## Browser surfaces

`::selection` gold background with ink text; `caret-color` rust; thin warm scrollbars
(`butter-line` on `paper`); focus-visible ring on every control: **3px solid gold at 2px offset**.

## Implementation

- **Location:** the React app lives in `frontend/` (`cd frontend && npm run dev`).
- **Tokens:** `frontend/src/index.css` (`@theme`, base rules, `.ea-eyebrow`). Do not hard-code hex
  values in screens; the documented exceptions are the shell's sidebar item colours, the gradients,
  the prototype pill, the viewfinder background and the dashboard's health tiles.
- **Components:** `frontend/src/components/ui/` (`Button`, `Card`, `Badge`, `Field`, `Dialog`,
  `Table`, `Tabs`, `MetricStrip`, `EmptyState`, `PageHeader`).
- **Shell:** `frontend/src/components/layout/` (`TopBar`, `Sidebar`, `nav.ts` group labels) and
  `frontend/src/components/brand/Logo.tsx`.
- **Routing:** React Router with `HashRouter`. Role guards redirect a signed-in user to their own
  portal.
- **Reference:** `design/screens/` remains the layout and screen-flow record. Where the prototype
  and the app differ in content, the app is newer and wins (for example BR = max(BR_w, BR_season),
  policy settings and partial spool returns).

## Accessibility

- All text ≥ 4.5:1; large text ≥ 3:1. Amber surfaces use `on-amber`; gold surfaces use `rust-deep`.
- 44px targets for controls, nav, tabs and breadcrumbs.
- Icon-only controls keep an accessible name at every breakpoint.
- Visible labels on inputs; one H1 per page; logical heading order.
- Status is never conveyed by colour alone: the badge text names the state.

## What not to do

- Do not reintroduce maroon `#7B1113`, the SRS gold `#F2B705`, `#5A0F14`, or the 24 November
  neutral palette (`#171717`, `#FAF9F6`, `#F5A623`, `#E7E2D6`, `#5F5F5F`, `#FFFBEA`).
- Do not add gradients beyond the sidebar and sign-in panel; no gradient text, glass or emoji icons.
- Do not put white text on amber or gold.
- Do not restyle screens one by one; change the shared component.
- Do not change copy, data, state logic, routes or SRS behaviour in a styling pass.
