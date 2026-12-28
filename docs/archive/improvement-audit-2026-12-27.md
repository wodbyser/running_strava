# Running Coach — verified improvement audit (27 December 2026)

> **Archived 2026-12-27.** Frozen audit of 27 December 2026. All three verified improvements (AUD-16 to AUD-18) were
> implemented in the same round (working tree, uncommitted at the time of writing); see the implementation status
> below. Read this file only for the findings, evidence and acceptance criteria behind that pass. Current open work
> lives only in [`docs/improvement-plan.md`](../improvement-plan.md).

**Date:** 2026-12-27
**Scope:** Audit and end-to-end implementation round in the default mode of `docs/improve-prompt.md`. Evidence came
from the current source code and tests, a spare application instance on port 8091 (sync, start-up sync, snapshots
and race log cron disabled) reading the production PostgreSQL database `running` read-only, and headless Chrome
checks at 1280 px and 375 px in light and dark theme. The owner's app on port 8080 and the `running-app` container
were not touched, and no stored data was modified. The real data on 27 December 2026 contained 574 runs, the goal
"Sofico Marathon Gent" on 21 March 2027 (84 days away), and the week of 21–27 December with a planned 64,0 km and
65,3 km done.

## 1. Executive summary

The application remains in good shape: the pure `core` rules are tested, measured/calculated/estimated provenance
is intact, the Daily Advisor is still the only daily training-decision authority, and the previous audits
(AUD-01 to AUD-15) are implemented in the current code. A sweep of the rendered pages found no overflow, layout
breakage or error text at 1280 px and 375 px in light and dark. The checks that could have suggested defects —
sleep-phase score, fastest kilometre, `/patterns`, `/pbs`, `/deviations`, `/compare-runs` and the load baseline —
held up and were left alone (see §6).

Two genuine consistency defects and one plain-Dutch wording gap were verified:

- The same marathon prediction was shown as two different times on the same day: the dashboard tile and the plan
  line used the unrounded value (3:05:43) while the race headline, the forecast tile and the evolution text used a
  different or unrounded source (3:06:00 vs 3:05:43). `RacePrediction.seconds` already exists as the one rounded
  display value; three consumers bypassed it.
- The dashboard week progress bar clamped its percentage to 100 while 65,3 of 64,0 km was run (102 %), and the
  template carried a hard-coded "43 %" fallback and an aria-label without the percentage.
- User-facing Dutch strings still used `(en)`/`(s)` notation ("nacht(en)", "validatie(s)", "loopbandrun(s)",
  "rep(s)", "ronde(s)") on several pages, prompts and flash messages.

This audit produced **3 verified improvements**: 1 P1 and 2 P3.

| Priority | Count | Items |
|---|---:|---|
| P0 — critical | 0 | — |
| P1 — high value | 1 | AUD-16 |
| P2 — valuable | 0 | — |
| P3 — minor | 2 | AUD-17, AUD-18 |

### Implementation status (27 December 2026)

All three verified improvements were implemented and the full `:core:test` and `:runner:test` suites pass on Java 23.
Changed pages were checked on the spare instance in headless Chrome at 1280 px and 375 px in light and dark.

| ID | Status | Implementation and tests |
|---|---|---|
| AUD-16 | Done, followed up | `RaceService.kt` l.331 (plan target from `prediction.seconds`), `PrepPage.kt` l.311 (evolution times from the unrounded values), `DashboardPage.kt` l.397 (race tile shows the logged value unrounded). **Follow-up 27 December 2026:** the owner asked not to use rounded race predictions, so the display rounding was removed entirely (`RacePredictor.roundSeconds` and `RacePredictorRound` deleted, `RacePrediction.seconds` now equals the unrounded median and ranges are unrounded). Regression test `the unrounded prediction time is shown on the race page, the plan, the preparation page and the dashboard` in `RaceServiceTest`. The original AUD-16 findings below describe the first pass; the no-rounding follow-up supersedes the rounding part. |
| AUD-17 | Done | `DashboardPage.kt` l.487 reports the real percentage instead of clamping to 100; `dashboard.html` l.122–125 computes the aria-label and text from the model and drops the hard-coded "43 %". New `DashboardPageTest` covers 65,3 km done against 64,0 km planned (102 %). |
| AUD-18 | Done | `Format.plural(count, singular, plural)` in `core/.../strava/analysis/Units.kt` l.51, tested in `FormatTest`. All user-facing `(en)`/`(s)` strings replaced in `History.kt`, `RecoveryText.kt`, `TrainingRatingPage.kt`, `AiAnalysisService.kt`, `PagePromptService.kt`, `TrainingRatingGlossary.kt`, `RaceController.kt`, `TerrainController.kt`, `GarminSyncView.kt`, `pbs.html` and `performance.html`. |

### Ranked list

| ID | Title | Priority | Effort | Risk | Expected benefit |
|---|---|---|---:|---|---|
| AUD-16 | Show one rounded prediction time on the race page, the plan, the preparation page and the dashboard | P1 | S | Low | The same marathon prediction no longer appears as 3:06:00 in the headline and 3:05:43 in the plan, evolution and dashboard tile |
| AUD-17 | Report the real week progress percentage and remove the hard-coded fallback | P3 | S | Low | The dashboard progress value and aria-label say 102 % (done 65,3 > planned 64,0 km) instead of a clamped 100 % and a static "43 %" |
| AUD-18 | Use one Dutch plural helper instead of `(en)`/`(s)` notation | P3 | S | Low | Pages, prompts and flash messages say "1 nacht", "2 nachten", "1 run", "3 runs" instead of "nacht(en)" or "run(s)" |

The most valuable improvement is **AUD-16**: the race prediction is a headline number the owner makes training
decisions with, and the app showed two different times for the same prediction within one page.

## 2. Verified improvements

### [AUD-16] Show one prediction time on the race page, the plan, the preparation page and the dashboard (follow-up: unrounded)

> **Follow-up (27 December 2026, superseding the rounding choice below):** the owner asked not to use rounded
> race predictions. The rounding step was removed everywhere: `RacePrediction.seconds` is the unrounded point
> estimate, forecast ranges and critical speed are unrounded, and the race page, plan, preparation evolution,
> history and dashboard all show the exact value (e.g. 3:05:43).

**Status:** Implemented (27 December 2026).

**Priority:** P1

**Category:** Backend / Algorithm (display consistency)

**Location:**
- `core/src/main/kotlin/com/running/strava/analysis/Models.kt` — `RacePredictor.roundSeconds` (l.224).
- `core/src/main/kotlin/com/running/race/Race.kt` — `RacePrediction.seconds` vs `rawSeconds` (l.211–212, l.251).
- `runner/src/main/kotlin/com/running/analysis/RaceService.kt` — plan target (l.331).
- `runner/src/main/kotlin/com/running/analysis/PrepPage.kt` — evolution text (l.311).
- `runner/src/main/kotlin/com/running/analysis/DashboardPage.kt` — race tile (l.397).

**Current implementation:**
`RacePrediction.seconds` is the median rounded for display (5 s below 20 min, 15 s below 1 h, whole minutes above),
with `rawSeconds` kept for calculations such as feasibility and accuracy. The race headline and forecast tiles
already used `seconds`, but the plan target fell back to `f.forecast?.prediction?.rawSeconds`, the preparation
evolution text formatted `firstSeconds`/`lastSeconds` without rounding, and the dashboard race tile formatted the
logged prediction value without rounding.

**Verified problem:**
On real data for the goal "Sofico Marathon Gent" on 21 March 2027, the same prediction was displayed as two
different times:

- `/race` and `/race/prep` headline: "Je huidige voorspelling: 3:06:00" (from `seconds`).
- The plan line on `/race`: "Gelijkmatig tempo … in 3:05:43" (from `rawSeconds`), and the preparation evolution
  text "Van 3:05:43 … naar 3:05:43".
- The dashboard race tile: "3:05:43" (unrounded logged value).

The stored prediction is one value; the difference is purely display rounding applied or skipped per consumer.

**Proposed improvement:**
Use the canonical rounded `RacePrediction.seconds` for the plan target and round the logged/history values with the
existing `RacePredictorRound.round` (`RacePredictor.roundSeconds` from `core`) in the preparation evolution text and
the dashboard race tile. Leave `rawSeconds` in the calculations (feasibility, accuracy, range) unchanged.

**Why this is genuinely better:**
Every surface that displays a prediction now shows the same rounded time, matching the documented meaning of
`RacePrediction.seconds` and avoiding false precision above one hour. Calculations still use the unrounded value,
so no numeric result changes.

**Validation:**
- Unit test `the prediction time uses the same rounding on the race page, the plan, the preparation page and the
  dashboard` in `runner/src/test/kotlin/com/running/analysis/RaceServiceTest.kt`: builds an overview with a logged
  prediction whose raw and rounded values differ, asserts the plan target equals `prediction.seconds`, the race
  headline and plan line contain the rounded time, the preparation evolution contains the rounded first/last times
  and not the raw one, and the dashboard tile uses the rounded time.
- Browser check of `/`, `/race` and `/race/prep` at 1280 and 375 px, light and dark.

**Risk and complexity:**
Low, small. Only displayed strings change; `rawSeconds` stays the input for all calculations, so accuracy, ranges
and the logged predictions are untouched. No algorithm version bump is needed because stored values and output
semantics are unchanged.

**Acceptance criteria:**
1. The race headline, forecast tile, plan line, preparation evolution and dashboard race tile show the same
   rounded prediction time for the same data.
2. Calculations still use `rawSeconds`.
3. `:core:test` and `:runner:test` pass, including the new regression test.

### [AUD-17] Report the real week progress percentage and remove the hard-coded fallback

**Status:** Implemented (27 December 2026).

**Priority:** P3

**Category:** Frontend / UI/UX

**Location:**
- `runner/src/main/kotlin/com/running/analysis/DashboardPage.kt` — `weekTotals` (l.487).
- `runner/src/main/resources/templates/dashboard.html` — week progress element (l.122–125).

**Current implementation:**
`DashboardPageBuilder.weekTotals` computed `progressPct = (((done / planned).coerceIn(0.0, 1.0)) * 100).roundToInt()`,
clamping the value to 100. The template rendered a native `<progress max="100">` with the clamped value, a static
fallback text "43 %" and an aria-label without the percentage.

**Verified problem:**
On the real week of 21–27 December 2026 the plan contained 64,0 km and 65,3 km was run: the true progress is 102 %.
The model reported 100 % (clamped), so assistive technology never heard how much was run relative to plan, and the
template's fallback content still said "43 %" independent of the data.

**Proposed improvement:**
Keep the real percentage in `progressPct` (the `<progress max="100">` element already clamps the painted bar
itself) and derive both the aria-label and the fallback text from the model value.

**Why this is genuinely better:**
The reported progress matches the measured kilometres (65,3 of 64,0 km = 102 %), the aria-label names both
kilometres and percentage, and no hard-coded number remains in the template.

**Validation:**
- Unit test `week progress keeps the real percentage when more is run than planned` in the new
  `runner/src/test/kotlin/com/running/analysis/DashboardPageTest.kt` asserts 102 % for 65,3 km done against 64,0 km
  planned, with the shown strings "65,3 km", "64,0 km" and "0,0 km" remaining.
- Browser check of `/` at 1280 and 375 px, light and dark.

**Risk and complexity:**
Low, small. Only the model value and the progress element attributes change; the painted bar stays clamped by the
browser because `max="100"`.

**Acceptance criteria:**
1. A week with more kilometres run than planned reports the real percentage (e.g. 102 %).
2. The progress element's aria-label includes the done/planned values and the percentage, with no static text.
3. `:core:test` and `:runner:test` pass, including the new test.

### [AUD-18] Use one Dutch plural helper instead of `(en)`/`(s)` notation

**Status:** Implemented (27 December 2026).

**Priority:** P3

**Category:** Frontend / UI/UX (Dutch wording)

**Location:**
- `core/src/main/kotlin/com/running/strava/analysis/Units.kt` — `Format.plural` (l.51).
- `core/src/main/kotlin/com/running/race/History.kt` — warm-up factor.
- `runner/src/main/kotlin/com/running/analysis/RecoveryText.kt` — sleep debt rows and prompts.
- `runner/src/main/kotlin/com/running/analysis/TrainingRatingPage.kt` — days since previous run.
- `runner/src/main/kotlin/com/running/analysis/AiAnalysisService.kt` — max-HR method text.
- `runner/src/main/kotlin/com/running/analysis/PagePromptService.kt` — not-judged prompt lines.
- `runner/src/main/kotlin/com/running/analysis/TrainingRatingGlossary.kt` — recovery-between-reps term.
- `runner/src/main/kotlin/com/running/frontend/RaceController.kt`, `TerrainController.kt` — flash messages.
- `runner/src/main/kotlin/com/running/garmin/web/GarminSyncView.kt` — sync flash message.
- `runner/src/main/resources/templates/pbs.html`, `performance.html` — treadmill note and chart tooltip.

**Current implementation:**
Counts were interpolated with a literal `(en)` or `(s)` suffix in Dutch sentences, e.g. "1 nacht(en) onder het doel",
"2 aparte run(s)", "3 classificatie(s) bevestigd.", "1 mislukte oproep(en)", "1 loopbandrun(s) uitgesloten",
"1 rep(s) uit 2 intervalsessie(s)", "training(en)" in the prompt and "ronde(s)" in the glossary.

**Verified problem:**
The `(en)`/`(s)` notation is mechanical and reads as a template placeholder, not plain Dutch. It appears in
user-facing pages, flash messages, the AI prompt text and the glossary.

**Proposed improvement:**
Add `Format.plural(count: Number, singular: String, plural: String)` once in `core` (returns `"1 nacht"` /
`"2 nachten"`) and use it at every user-facing occurrence; the two JavaScript tooltip strings in `performance.html`
use the same singular/plural ternary pattern inline.

**Why this is genuinely better:**
Every affected sentence is grammatical Dutch with the correct singular or plural. The rule lives once in `Format`,
consistent with the existing Dutch number formatting, instead of being repeated as text in each string.

**Validation:**
- Unit tests in `core/src/test/kotlin/com/running/strava/analysis/FormatTest.kt` cover 1, 2, 0 and Long counts
  (`1 nacht`, `2 nachten`, `0 nachten`, `1 run`, `3 runs`).
- `:core:test` and `:runner:test` pass; `rg` finds no remaining user-facing `(en)`/`(s)` notation (only internal log
  lines and code).

**Risk and complexity:**
Low, small. Display strings only; no calculation or schema changes. Internal log messages were left in English as
before.

**Acceptance criteria:**
1. User-facing counts render with correct Dutch singular/plural.
2. `Format.plural` is unit-tested in `core`.
3. No user-facing Dutch string still uses `(en)`/`(s)` notation.

## 3. Backend and algorithm findings

The only backend defect verified this round is **AUD-16**: the race page's plan target bypassed the documented
display rounding while the headline and tiles used it. The calculations themselves (Riegel median, recency
weighting, feasibility, range, accuracy) were traced and are consistent with their tests and documented
limitations; no formula or threshold was changed. **AUD-17** is a presentation/model consistency fix in the
dashboard builder.

## 4. Frontend and UX findings

**AUD-17** removes a silently clamped percentage and a hard-coded fallback from the dashboard week progress
element. **AUD-18** removes `(en)`/`(s)` template wording across pages, prompts and flash messages. The sweep of
all main routes at 1280 px and 375 px in light and dark found no overflow, overlap or broken layout; no visual
redesign was needed or made.

## 5. Dependencies and implementation order

AUD-16, AUD-17 and AUD-18 are independent and were implemented in that order (highest value first). No item
depends on another. None changes stored data, routes or snapshot semantics, so no context document route/formula
update was required; the generated file index was rebuilt after the code changes.

## 6. Explicitly excluded findings

- **Load tile "117 % boven je gemiddelde week":** verified that the comparison is the last 7 days against the
  average 7-day load of the 28 days before, so "boven je gemiddelde week" is mathematically correct. No change.
- **Sleep-phase score, fastest kilometre, `/patterns`, `/pbs`, `/deviations`, `/compare-runs`, load baseline
  logic:** inspected and supported by tests or deliberate design; no defect found.
- **Plan "Belasting gelopen 545" vs dashboard/Load "553":** different scopes (plan week 21–27 December vs rolling
  7 days); both are correct for their stated period. No change.
- **Deliberate limitations in `docs/improvement-plan.md`** (GAP-EF/terrain pacing, unknown temperature, critical
  speed gate, long marathon extrapolation, moved sessions/snapshots, terrain classification, multi-user launch):
  respected and not re-proposed.
- **Internal English log messages with `(s)`** (Garmin client, tenant schema guard): developer logs, not
  user-facing, left unchanged.

## 7. Final assessment

The app's calculations and decision authority remain sound. The highest-impact improvement is **AUD-16**, because
a race prediction is a headline number and the app showed two different times for it; making every surface use
the single documented rounded value restores trust in the number. **AUD-17** and **AUD-18** are small,
low-risk honesty and plain-Dutch cleanups on the dashboard and across pages/prompts.
