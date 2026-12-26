# Running Coach — verified improvement audit (26 December 2026)

> **Archived 2026-12-26.** Frozen audit of 26 December 2026. All four verified improvements (AUD-12 to AUD-15) were
> implemented in the same round (working tree, uncommitted at the time of writing); see the implementation status
> below. Read this file only for the findings, evidence and acceptance criteria behind that pass. Current open work
> lives only in [`docs/improvement-plan.md`](../improvement-plan.md).

**Date:** 2026-12-26
**Scope:** Audit and end-to-end implementation round starting at commit `3c32af5`. The audit phase was read-only;
the verified improvements were implemented directly afterwards in the default mode of `docs/improve-prompt.md`.
Evidence came from the source code and tests, a spare application instance on port 8091 (sync, schedulers and
snapshots disabled) reading the production PostgreSQL database `running`, and headless Chrome checks at 1280 px and
375 px in light and dark theme. The owner's app on port 8080 and the `running-app` container were not touched, and
no stored data was modified. The audit scenario used real data from 26 December 2026: a planned long run of 22 km
("W1 T6 Lange duurloop", 22.0 km, 129 min) completed and synced before the day's advice was closed.

## 1. Executive summary

The application remains in good shape: the pure `core` rules are tested, measured/calculated/estimated provenance
is intact, the Daily Advisor is still the only daily training-decision authority, and all AUD-01 to AUD-11 items
were verified as implemented before this pass. No P0 defect (corrupted data, broken decision authority or silently
altered measurement) was found.

The 26 December data exposed one real correctness gap with two faces: once a training is completed, the Daily
Advisor closes the day with rest (`training_al_gedaan`), and several consumers copied that resting remainder as if
it were the day itself. The weekly plan treated the completed day as a rest day, dropped its measured 22 km from the
totals and marked it "Aangepast", while the dashboard already showed "Training voltooid" and 65,3 km. The Today page
and calendar showed "Rustdag" as the recommendation for the same day. Both were fixed from one shared mapping
(`AdviceKind.doneKind` / `DailyAdvice.displayKind`).

This audit produced **4 verified improvements**: 1 P1, 1 P2 and 2 P3.

| Priority | Count | Items |
|---|---:|---|
| P0 — critical | 0 | — |
| P1 — high value | 1 | AUD-12 |
| P2 — valuable | 1 | AUD-13 |
| P3 — minor | 2 | AUD-14, AUD-15 |

### Implementation status (26 December 2026)

All four verified improvements were implemented and the full `:core:test` and `:runner:test` suites pass on Java 23
(`JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:test`: BUILD SUCCESSFUL, exit code 0,
1434 passing test lines). Changed pages were checked on the spare instance in headless Chrome at 1280 px and 375 px
in light and dark theme.

| ID | Status | Implementation and tests |
|---|---|---|
| AUD-12 | Done | `AdviceKind.doneKind` (`DailyAdvice.kt` l.65), `DailyAdvice.displayKind` (l.249); `WeeklyPlanner.todayDay` uses `displayKind`; `kmRange`/`minutesRange` count measured km/minutes when a training is done on or before today (`WeeklyPlan.kt` l.245, l.586, l.595). Regression test `a training completed today counts as a training day, not as rest` in `WeeklyPlannerTest`; `DailyAdviceTest` checks `displayKind`. |
| AUD-13 | Done | `DailyAdvicePageBuilder` uses `displayKind` and shows "Training voltooid" after `training_al_gedaan` for kind, recommendation and prompt (`DailyAdvicePage.kt` l.48, l.124–129, l.180); `CalendarService` uses `advice.displayKind` (`CalendarService.kt` l.65). Tests in `DailyRecommendationServiceTest` and `CalendarServiceTest`. |
| AUD-14 | Done | `BlocksPage.kt` formats HRV and resting-HR medians and differences at one decimal with trailing-zero trim (l.218–219, l.338–342, l.355–356, l.378–380). Test `a half-beat resting heart rate difference shows as 46,5 and -0,5, not as two 47s with -1` in `BlocksControllerTest`. |
| AUD-15 | Done | `PerformanceController.overview` passes the chosen period's defaults as `wBase` (l.93); `windowForm` compares the hint against `wBase` when present and falls back to the static spec default otherwise (`fragments.html` l.140–150). Test `the window hint follows the chosen period, not the static fallback` in `PerformanceControllerTest`. |

### Ranked list

| ID | Title | Priority | Effort | Risk | Expected benefit |
|---|---|---|---:|---|---|
| AUD-12 | Count a training completed today as a training day in the weekly plan | P1 | S | Low | `/week` no longer shows a completed run as rest/"Aangepast" and no longer drops its measured 22 km from the week total |
| AUD-13 | Show a completed training day as completed with its measured kind on `/today`, `/calendar` and in the prompt | P2 | S | Low | The Today page, calendar and AI prompt say "Training voltooid" with the measured kind instead of recommending "Rustdag" after the session is done |
| AUD-14 | Keep half-unit resting-HR and HRV medians visible in the `/blocks` comparison | P3 | S | Low | The blocks page shows 47 vs 46,5 and −0,5 bpm instead of two 47s with an impossible −1 bpm difference |
| AUD-15 | Compare the `/performance` window hint with the chosen period's default | P3 | S | Low | The default "Alles" view no longer shows a 365-day window with the hint "(standaard 90)" |

The most significant opportunity is **AUD-12**: the weekly plan is a daily decision surface, and on a completed day
it contradicted both the measured training and the dashboard about what was done, whether it was on plan and how
much the week contained. **AUD-13** closes the matching wording gap on the Today page, calendar and prompt.
**AUD-14** and **AUD-15** are small honesty/consistency fixes on `/blocks` and `/performance`.

## 2. Verified improvements

### [AUD-12] Count a training completed today as a training day in the weekly plan

**Status:** Implemented (26 December 2026).

**Priority:** P1

**Category:** Backend / Algorithm

**Location:**
- `core/src/main/kotlin/com/running/coach/WeeklyPlan.kt` — `WeeklyPlanner.todayDay` (l.245), `kmRange` (l.586),
  `minutesRange` (l.595), `kindOf` (removed; now `AdviceKind.doneKind`).
- `core/src/main/kotlin/com/running/coach/DailyAdvice.kt` — `AdviceKind.doneKind` (l.65), `DailyAdvice.displayKind`
  (l.249).

**Current implementation:**
When a run has already been recorded today, `DailyAdvisor.recommend` returns `AdviceKind.REST` with
`rule = "training_al_gedaan"` and the lead "Je training van vandaag is al binnen. De rest van de dag is herstel."
This is correct for the remainder of the day. `WeeklyPlanner.todayDay` copied `advice.kind` as the day kind, so the
completed day became a rest day. `kmRange` and `minutesRange` only used measured values for dates strictly before
`today`; for `today` they read the advice's estimated range (`kmLow`/`kmHigh`, `minutesLow`/`minutesHigh`), which is
`null` for a rest advice. Past days already used `kindOf(done)`; the helper was private to `WeeklyPlanner`, so the
same mapping could not be shared.

**Verified problem:**
On real data after the completed long run on 26 December 2026 (22.0 km, 129 min; planned `LONG` 22 km):

- `/week?week=2026-12-21` showed 26 December with kind "Rustdag" and the day marked "Aangepast" instead of the
  planned long run that was done.
- The week total on `/week` was "Afstand 43,3 km" (the remaining forecast only) and missed the measured 22 km,
  while the dashboard `/` and `/plan` already showed "Gepland 64,0 km" and "Gelopen 65,3 km".
- The week had one rest day too many (`restDays`) and no long run marked (`longRunDate`), because both were derived
  from the day's rest kind and the day was not counted as a training day.

The underlying data was complete and measured; the plan summary contradicted it solely because "today" was handled
as a forecast day after its training was already in.

**Proposed improvement:**
Use one shared mapping for a completed day:

1. Move the done-to-kind mapping into `AdviceKind.doneKind(done)` (hardest run's `SessionClass` → `AdviceKind`) and
   add `DailyAdvice.displayKind` = `doneKind(done) ?: kind` when `rule == "training_al_gedaan"`, else `kind`.
2. In `WeeklyPlanner.todayDay`, use `advice.displayKind` as the day kind. `PlanMath.status` still decides the plan
   verdict, so a session that really differs from the plan remains `DIFFERENT`.
3. In `kmRange`/`minutesRange`, first check "not after today and has a done training" and use the measured
   kilometres and moving minutes; keep the previous before-today-else-future branches for all other days.

**Why this is genuinely better:**
The weekly plan now reflects the measured training that was actually done: the measured kilometres and minutes
count in the week totals, the day is not counted as rest, the long run is found where it was run, and `/week`, `/`,
`/plan` and `/calendar` no longer contradict each other on a completed day. Missing values are still never filled
with estimates: a measured run uses its measured numbers, and a day without a measured run keeps the previous
estimate-or-null behaviour.

**Validation:**
- Reproduction on the spare instance with the real 26 December data: before the fix `/week` showed "Aangepast" and
  "Afstand 43,3 km"; after the fix `/week?week=2026-12-21` shows "Gedaan: W1 T6 Lange duurloop · 22,0 km",
  "Volgens plan", "Samen 65,3 km", and `/calendar` shows 26 December as planned long 22 km with 22,0 km run.
  `/` and `/plan` still show "Gepland 64,0 km" and "Gelopen 65,3 km".
- Regression test in `core/src/test/kotlin/com/running/coach/WeeklyPlannerTest.kt`:
  `a training completed today counts as a training day, not as rest` asserts the day kind is `LONG`, status `DONE`,
  not rest, `longRunDate` is today, totals include measured km/minutes and the rest-day count matches.
- `DailyAdviceTest` asserts a completed `LONG` run keeps `displayKind = LONG` while the advice's own `kind` remains
  `REST`.

**Risk and complexity:**
Low, small. Only days with a measured training on or before today change. The Daily Advisor's own advice
(`kind`, `rule`, `lead`, stored snapshot content) is unchanged, so no snapshot or algorithm version bump is needed.
The fix is display/aggregation only; `PlanMath.status` still flags a genuinely different session.

**Acceptance criteria:**
1. A day with a completed run is counted as a training day in `/week` with its measured kind, km and minutes, even
   when it is today.
2. A completed run that matches the plan shows "Volgens plan"; a different completed run still shows its deviation
   status.
3. Week totals on `/week` agree with the measured run totals shown on `/` and `/plan`.
4. `:core:test` and `:runner:test` pass, including the new regression test.

### [AUD-13] Show a completed training day as completed with its measured kind on `/today`, `/calendar` and in the prompt

**Status:** Implemented (26 December 2026).

**Priority:** P2

**Category:** Backend / Frontend (UI/UX and prompt consistency)

**Location:**
- `core/src/main/kotlin/com/running/coach/DailyAdvice.kt` — `AdviceKind.doneKind` (l.65), `DailyAdvice.displayKind`
  (l.249).
- `runner/src/main/kotlin/com/running/analysis/DailyAdvicePage.kt` — `DailyAdvicePageBuilder.build` (l.48),
  `kind()`/`recommended()` (l.124–129), `promptBlock` (l.180).
- `runner/src/main/kotlin/com/running/analysis/CalendarService.kt` — advice kind for the calendar (l.65).
- Existing special case to align with: `DashboardPage.kt` l.248–251 ("Training voltooid" / "Vandaag afgerond").

**Current implementation:**
The Daily Advisor returns the closing rest advice (`kind = REST`, `rule = "training_al_gedaan"`) after a training is
in; its lead explicitly says the rest of the day is recovery. The dashboard already replaces the kind with
"Training voltooid", but `/today` used `advice.kind.label` as the headline and as the "Aanbevolen" line, the
calendar stored `advice.kind` as the day's recommendation, and the AI prompt printed
"Aanbevolen training: Rustdag". `DailyAdvice` had no display kind, so every consumer decided on its own.

**Verified problem:**
On 26 December 2026 after the 22 km long run, the rendered `/today` page showed "Rustdag" as the day kind and
recommendation (the dashboard showed "Training voltooid"), `CalendarService` exposed `REST` for 26 December, and
`DailyAdvicePageBuilder.promptBlock` sent "Aanbevolen training: Rustdag" to the AI. At the same time the page showed
the completed long run of 22.0 km and its lead "Je training van vandaag is al binnen". A user reading `/today` or the
calendar is told the day is a rest day after already having trained, and the AI receives the same false hint.

**Proposed improvement:**
Use the shared `DailyAdvice.displayKind` from AUD-12:

1. `/today`: the headline kind is "Training voltooid" for `training_al_gedaan`; the "Aanbevolen" line uses
   `displayKind.label` (plus distance/duration when present).
2. Calendar advice uses `advice.displayKind`.
3. The generated prompt block uses `advice.displayKind.label`.
   `DailyAdvice.kind` remains `REST`; the advisor's rule and snapshot semantics are unchanged.

**Why this is genuinely better:**
Every page tells the same story: the day is shown as completed with the training that was actually measured, and
the AI is no longer told the recommended training was a rest day it knows was already done. It removes a
page-to-page contradiction without creating a second decision authority: the Daily Advisor still decides; this is
only the label for the already-done day.

**Validation:**
- `runner/src/test/kotlin/com/running/analysis/DailyRecommendationServiceTest.kt`:
  `a completed training day says completed and keeps its measured kind, not a rest day` asserts the page kind
  "Training voltooid", the recommendation starting with the measured kind and the prompt's "Aanbevolen training".
- `runner/src/test/kotlin/com/running/analysis/CalendarServiceTest.kt`:
  `a completed training today keeps the measured kind on the calendar, not rest` asserts calendar and week kind
  match `displayKind` and the planned kind stays `LONG`.
- Live checks on the spare instance after a training day: `/today` shows "Training voltooid" and "Aanbevolen
  Lange duurloop"; `/calendar?month=2026-12&day=2026-12-26` labels 26 December "advies: lang".

**Risk and complexity:**
Low, display-only. Existing snapshots stay immutable; no stored advice changes. The prompt line changes only for a
completed day, where it now names the training that was done.

**Acceptance criteria:**
1. After a training is recorded today, `/today` shows "Training voltooid" and the measured kind as recommendation,
   not "Rustdag".
2. `/calendar` shows the measured kind for that day, matching `/today`.
3. The prompt block states the measured training kind for a completed day.
4. `DailyAdvice.kind` and stored snapshot format are unchanged; tests pass.

### [AUD-14] Keep half-unit resting-HR and HRV medians visible in the `/blocks` comparison

**Status:** Implemented (26 December 2026).

**Priority:** P3

**Category:** Frontend / Data presentation (honesty and precision)

**Location:**
- `runner/src/main/kotlin/com/running/analysis/BlocksPage.kt` — recovery line (l.218–219), `metric`/`diff`/`absText`
  helpers (l.338–342), HRV/resting-HR tiles (l.355–356), table rows (l.378–380).

**Current implementation:**
`BlocksPage` formats the HRV and resting-heart-rate medians and their differences with zero decimals (the default
`d = 0` in `metric` and `absText`, and `diff(..., 0)` in the recovery line). The block data stores medians as
`Double`; only the display rounded them.

**Verified problem:**
With real data for block A (`fromA=2026-10-24&tillA=2026-12-04`) and block B
(`fromB=2026-10-30&tillB=2026-12-10`), both with 42 measured mornings, the stored resting-HR medians are 47 and 46.5
bpm. The page rendered both as "47 bpm" and the difference as **"−1 bpm"** (also in the "Herstel" summary line),
which contradicts the two displayed medians and overstates the change by a factor of two. HRV medians were also
rounded to whole milliseconds, so any half-unit HRV median would suffer the same false precision loss.

**Proposed improvement:**
Format the resting-HR and HRV medians and differences at one decimal and trim trailing zeros (`Format.decimal(...,
1, trim = true)`), so integer medians keep showing "47 bpm" and half-unit medians show "46,5 bpm" and "−0,5 bpm".
Add the `trim` parameter to the local helpers and use it for these two metrics; keep other metrics at their current
precision.

**Why this is genuinely better:**
The displayed medians and their difference are arithmetically consistent, the real half-beat difference is no
longer misrepresented as a full beat, and whole-number values still show without a needless ",0". This directly
supports the honesty rule that shown numbers must be faithful to measured data.

**Validation:**
- Regression test in `runner/src/test/kotlin/com/running/analysis/BlocksControllerTest.kt`:
  `a half-beat resting heart rate difference shows as 46,5 and -0,5, not as two 47s with -1` seeds 42 mornings per
  block with medians 47 and 46.5, renders `/blocks` and asserts "46,5 bpm" and "−0,5 bpm" and the absence of
  "−1 bpm".
- Real-data browser check on `/blocks` after the change: block comparison shows "46,5 bpm" and "−0,5 bpm".

**Risk and complexity:**
Very low, display-only. Integer medians are unchanged; half-unit HRV medians may now show one decimal, which is
faithful rather than new invention.

**Acceptance criteria:**
1. A 47 vs 46.5 bpm median shows "47 bpm", "46,5 bpm" and "−0,5 bpm" on `/blocks`.
2. Whole-number medians still show without a trailing ",0".
3. Tests and browser checks pass.

### [AUD-15] Compare the `/performance` window hint with the chosen period's default

**Status:** Implemented (26 December 2026).

**Priority:** P3

**Category:** Frontend / UI consistency

**Location:**
- `runner/src/main/resources/templates/fragments.html` — `windowForm(keys, anchor)` (l.140–150).
- `runner/src/main/kotlin/com/running/frontend/PerformanceController.kt` — `overview` windows (l.85–93).
- `runner/src/main/kotlin/com/running/analysis/PerformanceWindows.kt` — `forPeriod(days)` (l.131+).

**Current implementation:**
`/performance` has a page-level period filter whose default is "Alles". `PerformanceWindows.forPeriod(periodDays)`
turns that period into the base for every calculation window (for "Alles" the trend window is 365 days, power 365
days and the evolution chart 1095 days). A user-adjusted value is kept on top of that base, and the page only says
"Je bekijkt aangepaste periodes" when the value differs from the period base (`changedAgainst`). However,
`windowForm` printed the hint "(standaard X)" by comparing the input with the static `WindowSpec.default` (90 for
trend and power, 365 for evolution), never against the period base.

**Verified problem:**
The default rendered `/performance` page (period "Alles") showed the trend input
`Vergelijk de laatste [365] dagen (standaard 90)` and the power input `Vergelijk de laatste [365] dagen
(standaard 90)`, and the evolution input `[1095] dagen (standaard 365)`, while no "aangepaste periodes" banner was
shown and the period selector showed "Alles". `?period=4w` showed 28 days with the same "(standaard 90)" hints.
The hint contradicts the value that is actually the default for the selected period.

**Proposed improvement:**
Pass the period base windows from `PerformanceController.overview` (`wBase = baseWindows.values`) and let
`windowForm` compare the current value with `wBase[k]` when that attribute exists, falling back to
`spec[k].default` for other pages that reuse the fragment (`/load`, `/race`). No calculation or period default is
changed.

**Why this is genuinely better:**
"(standaard)" now means the default under the period the user is looking at, and an adjusted input names the
value that resetting would restore (e.g. "(standaard 28)" under "4 weken"). It aligns the hint with the existing
"aangepaste periodes" banner and reset link, without changing any number.

**Validation:**
- New test in `runner/src/test/kotlin/com/running/garmin/PerformanceControllerTest.kt`:
  `the window hint follows the chosen period, not the static fallback` asserts the default `/performance` trend
  field is 365 days with "(standaard)", and `?period=4w&trend=60` shows `(standaard 28)`.
- Existing `/performance` test `comparison windows are configurable and clamped` still passes; `/load` and `/race`
  tests cover the fallback path.
- Browser check of `/performance` at 1280/375 px in light and dark shows no layout breakage; the rendered HTML
  confirms the corrected hints, and the other `windowForm` pages (`/load`, `/race`) render with the unchanged
  static-default fallback.

**Risk and complexity:**
Very low, wording-only. Shared fragment behavior for pages without `wBase` is unchanged (null fallback).

**Acceptance criteria:**
1. Default `/performance` (period "Alles") shows "(standaard)" for period-set windows, not static "(standaard 90)"
   beside 365.
2. A hand-adjusted window names the period's default value.
3. Other `windowForm` pages keep their previous static-default hints.
4. Tests and browser checks pass.

## 3. Backend and algorithm findings

- **AUD-12 (P1, Algorithm):** the weekly planner treated a training completed today as rest and excluded its
  measured km/minutes from the weekly summaries. Fixed in core with one shared done-kind mapping and a measured-
  first range for today.
- **AUD-13 (P2, Backend/prompt + display):** the same closing-rest advice was shown as the day's recommendation on
  `/today`, the calendar and the AI prompt, contradicting the dashboard and the measured run. Fixed with
  `DailyAdvice.displayKind`, leaving the advisor's decision and snapshots intact.
- The Daily Advisor remains the only authority for daily training decisions. No formula, threshold, stored schema
  or snapshot serialization was changed. No new competing rule or version bump was needed.
- Areas checked without a new finding in this pass: the load/recovery calculations and provenance paths, race
  prediction/pacing inputs, EF trend statistics, Patterns comparability/Holm, deviations explanation, pain journal,
  physiology overrides, Garmin/Strava sync code and `PlanMath.status` rules. The existing AUD-01 to AUD-11 items
  were verified as implemented and were not re-reported.
- **AUD-14 (P3, presentation):** the blocks comparison rounded half-unit recovery medians and differences; fixed at
  the display layer only.
- **AUD-15 (P3, frontend consistency):** the period-aware window form's hint used the static fallback; fixed by
  passing the period base.

## 4. Frontend and UX findings

- **AUD-13** is the main user-visible UX finding: `/today` and `/calendar` called a completed training day a rest
  day while the dashboard already showed "Training voltooid". After the fix both show the measured training kind.
- **AUD-12** also had a visible frontend consequence: `/week` showed "Aangepast" and "Afstand 43,3 km" on a planned
  22 km run that was completed. After the fix it shows "Volgens plan" and "Samen 65,3 km".
- **AUD-14** fixes a visible arithmetic contradiction on `/blocks` ("47 bpm" vs "47 bpm" with "−1 bpm" difference).
- **AUD-15** fixes a visible contradictory hint on `/performance` ("365 dagen (standaard 90)").
- Browser checks were performed in headless Chrome on the changed pages at 1280 px and 375 px in light and dark:
  `/today`, `/calendar`, `/week`, `/blocks`, `/performance`. No layout break, cut-off, overlap or dark-theme
  readability regression was seen. No new visual redesign is proposed; the visual system was found consistent.

## 5. Dependencies and implementation order

1. **AUD-12** first: it introduces `AdviceKind.doneKind` / `DailyAdvice.displayKind` in core and fixes the weekly
   planner and totals. AUD-13 consumes the same shared mapping, so it was implemented right after it.
2. **AUD-13**: uses `displayKind` in the Today page builder, calendar and prompt; keeps `DailyAdvice.kind` unchanged.
3. **AUD-14** and **AUD-15** are independent display fixes and can be done in any order after AUD-12/AUD-13.
4. After implementation: run `JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:test`, repeat
   the real-data checks on `/week`, `/today`, `/calendar`, `/blocks` and `/performance`, and check the changed pages
   in a browser at 1280/375 px in light and dark. The context pack entries for the new shared mapping and the
   `windowForm` hint were updated in `docs/context/calculations.md` and `docs/context/pages-and-frontend.md`.

## 6. Explicitly excluded findings

- **Already implemented work:** AUD-01 to AUD-11 and IMP-01 to IMP-06 were verified as implemented in the current
  code (the items of the 23 and 24 December audits) and were not re-reported.
- **Deliberate limitations in `docs/improvement-plan.md` §2:** GAP-EF validation/terrain-aware race pacing,
  temperature/weather, course-profile/GPX pacing, the critical-speed validation gate, marathon extrapolation from
  half-marathon anchors, moving planned sessions and weekly snapshots/replay, terrain classification and the
  multi-user launch checklist remain deliberately as documented and are not defects.
- **Immutable daily snapshot for 26 December:** `/history` shows the 26 December snapshot with rule "plan" and the
  long run because it was captured before the run was imported. Snapshots are immutable by design; this was not
  changed and is not a defect.
- **`/load` week of 26 October "+1.951 %":** the row is already marked "na een onderbreking" and compares against a
  near-zero baseline; the calculation is arithmetically correct and the context is labelled. Not a defect.
- **`/load` week of 21 December "545" with "geen meting · week loopt nog":** a partial week is explicitly labelled
  as not yet complete; not a defect.
- **Chart tick UTC conversion:** the `new Date(v).toISOString()` tick formatting in `patterns.html` (l.130) and
  `performance.html` (l.614) / `charts.js` (l.700) is not visibly wrong on the rendered pages (ticks fall on
  day/midday boundaries); not confirmed as a defect, so no change.
- **Server timezone:** `DashboardPage.kt` (l.203) uses `ZoneId.systemDefault()` for "laatst bijgewerkt" and
  `DailySnapshotPage.kt` uses `Europe/Brussels`; with the deployed `TZ=Europe/Brussels` and the checked pages the
  displayed times matched the sync/capture records. Not confirmed as a defect.
- **`/performance` default period "Alles":** this is the existing page default (not introduced by this pass) and
  changing it would change what the main performance page shows on entering; it was left as is. AUD-15 only makes
  the hint truthful for whichever period is chosen.
- **Earlier browser screenshots:** 1280 px light and 375 px light/dark screenshots of the main pages (home, today,
  week, settings, history, patterns, performance, etc.) showed no visible breakage; no responsive/visual defect was
  claimed without confirmation.

## 7. Final assessment

There is no P0 issue: no corrupted stored data, no loss of measurement provenance and no competing training
authority was found. The most important improvement is **AUD-12**, because it repairs the weekly plan's view of a
completed day and makes the week total and plan verdict agree with the measured training. **AUD-13** is the
matching correctness fix for the Today page, calendar and AI prompt: a completed training is no longer presented as
a rest day. **AUD-14** and **AUD-15** are small but concrete honesty/consistency corrections on `/blocks` and
`/performance`.

All changes are local and low-risk; all tests pass and the affected pages were checked in a browser at 1280 px and
375 px in light and dark. The Daily Advisor remains the sole daily training-decision authority, measured data was
not altered, snapshots stay immutable, and tenant/multi-user behavior was not touched.
