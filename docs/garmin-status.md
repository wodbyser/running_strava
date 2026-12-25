# Garmin integration: status

The Garmin Connect integration is **built**. Every phase is approved by the owner; there is no open phase. This page
is the current summary. The designs, gate evidence and the 81-item backlog are frozen in [`archive/`](archive/README.md).

## What exists

| Area | Page | Algorithm | Notes |
|---|---|---|---|
| Sync and storage (Phase 1) | `/garmin` | – | Personal API key, 24 h bearer token, daily summaries and the Body Battery series. Gates 0-3 approved |
| Recovery (Phase 2) | `/recovery`, `/recovery/data` | `recovery-v3` | HRV, resting HR, sleep, sleep debt, Body Battery, stress; one conclusion, bands first, components shown, no score |
| Performance (Phase 3) | `/performance`, `/performance/run/{id}` | `performance-v2` | Efficiency, drift, decoupling, critical speed, zones, durability (baseline minute 20-30 when reliable), intervals, HRR over the last 30 s, comparable runs |
| Training load (Phase 4) | `/load`, `/load/response`, `/load/data` | `load-v3` | TRIMP load, acute/chronic without overlap, monotony/strain, recovery-adjusted load, session readiness, component split (cardiovascular, mechanical estimate, intensity, duration); missing days are unknown, not rest |
| Race (Phase 5) | `/race`, `/race/prep`, `/race/history`, `/race/data` | `race-v4` | Riegel + critical speed, range, goals, pacing, readiness, frozen prediction log; `/race/prep` follows one goal race with the evolution of its prediction (frozen or walk-forward, a direction only above the noise limit) |
| Pain journal (backlog #64) | `/pain` | – | Descriptive only, no diagnosis; shown next to the load and recovery of the 7 days before |

Source precedence: Strava owns activity identity, distance, pace, route, laps, streams and best efforts. Garmin owns
daily physiology. Values are never averaged across sources; the UI shows the source.

## Not built

Later backlog items (#12 illness pattern detection, #23 VO2max trend validation, #57 race simulation,
#60-#63/#65-#68 injury module, #69-#80 advanced analytics) are frozen in
[`archive/garmin-feature-backlog.md`](archive/garmin-feature-backlog.md). Each needs its own design and owner approval
before any code; none is active work.

## Where the detail is

- Field-level truth (types, null rates, units): [`archive/garmin-field-inventory.md`](archive/garmin-field-inventory.md)
- Strava ↔ Garmin activity matching: [`archive/garmin-data-provenance.md`](archive/garmin-data-provenance.md)
- Why a threshold or formula is what it is, and the owner decisions: [`archive/garmin-phase-2-design.md`](archive/garmin-phase-2-design.md)
  through [`archive/garmin-phase-5-design.md`](archive/garmin-phase-5-design.md)
- Per-item build status: [`archive/garmin-feature-backlog-progress.md`](archive/garmin-feature-backlog-progress.md)

Active improvements to these pages live in [`improvement-plan.md`](improvement-plan.md).
