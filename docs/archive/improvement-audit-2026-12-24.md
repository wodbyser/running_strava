# Running Coach — verified improvement audit (24 December 2026)

> **Archived 2026-12-25.** Frozen read-only audit of 24 December 2026. All seven verified improvements (AUD-05 to
> AUD-11) are implemented (see the status table below). Read this file only for the findings, evidence and acceptance
> criteria behind that pass. Current open work lives only in [`docs/improvement-plan.md`](../improvement-plan.md).

**Date:** 2026-12-24
**Scope:** Read-only audit at commit `d7ad635` (working tree clean). No application source code, data or owner stack
was changed. Baseline `./gradlew :core:test :runner:test` on Java 23 passed before the pass.

No browser session was run in this pass. Frontend and page findings were verified from templates, page builders,
repositories and tests; no browser-only visual, responsive or interaction claims are made below.

## 1. Executive summary

The application remains in good shape. The core calculations are pure and covered by tests, measured/calculated/
estimated/unknown provenance is established as a first-class concept, tenant isolation is explicit, and the Daily
Advisor is still the single authority for the daily training decision. This audit found no P0 defect (no corrupted
data, broken decision authority or silently altered measurement).

It found **7 verified improvements**: 1 P1, 4 P2 and 2 P3.

| Priority | Count | Items |
|---|---:|---|
| P0 — critical | 0 | — |
| P1 — high value | 1 | AUD-05 |
| P2 — valuable | 4 | AUD-06, AUD-07, AUD-08, AUD-09 |
| P3 — minor | 2 | AUD-10, AUD-11 |


## Implementation status (25 December 2026)

All seven verified improvements are implemented and the full `./gradlew :core:test :runner:test` suite passes on Java 23.

| ID | Status | Implementation and tests |
|---|---|---|
| AUD-05 | Done | `DeviationRun.terrainConfirmable`; `DeviationService` derives it from `TerrainSettings.enabled()` and `ElevationAssessment.gapCompatible`. A CONFIRMED terrain cause now needs eligible target and comparison runs; otherwise it stays POSSIBLE with an explicit explanation. Tests in `DeviationsTest` and `DeviationServiceTest`. |
| AUD-06 | Done | `AiAnalysisService.guardrailsBlock`/`wrapPagePrompt` take `includesPain`; Belasting passes `p.pain != null`, Klachten passes `true`; `PagePromptService.load` loads the pain journal. Tests in `AiPromptTest` and `PagePromptPainGuardrailTest`; `docs/ai-integration.md` updated. |
| AUD-07 | Done | `WeeklyPlan.stats()` sums `plannedDistanceKm`; `DashboardPage.weekTotals()`, `title()` and `planText()` use `plannedDistanceKm`. Regression test in `WeeklyPlanningServiceTest`. |
| AUD-08 | Done | `RaceFmt.parseTime`/`parsePaceKm` reject out-of-range minutes/seconds and use `toLongOrNull()`, returning null on overflow. Tests in `RaceServiceTest` and `RaceControllerTest`. |
| AUD-09 | Done | Per-tenant `StravaSyncCoordinator`; `/sync`, `/fetch-all`, `/fetch-remaining`, `/backfill-streams`, `/backfill-laps`, `/race/strava-recheck`, the scheduler/startup sync and `TenantBackfill` all run through it. Busy triggers show a Dutch warning and make no Strava call. Tests in `StravaSyncCoordinatorTest`, `StravaSchedulerGuardTest` and `StravaBusyControllerTest`. |
| AUD-10 | Done (wording only) | UI now says "tijdconstante 42 dagen: na die tijd weegt een anker nog ongeveer 37 %"; `halfLifeDays` renamed to `timeConstantDays` with `recencyWeight`; no formula or prediction change. Tests in `ModelTest` and `RaceServiceTest`. |
| AUD-11 | Done | `DailySnapshotPage` maps stored zone methods through `ZoneMethod.parse(...)?.label`; the training prompt no longer tags the whole zone block `[app-schatting]`, Garmin HR zones are untagged and app HR/pace zones keep the tag. Tests in `DailySnapshotServiceTest` and `PagePromptZoneProvenanceTest`. |

Ranked best improvements:

| ID | Title | Priority | Impact | Effort | Risk | Expected benefit |
|---|---|---|---:|---|---|---|
| AUD-05 | Stop using ungated GAP-EF to confirm a terrain cause in deviation explanations | P1 | High | M | Medium | A "confirmed" terrain explanation can no longer be produced from an unacknowledged, unchecked elevation source |
| AUD-06 | Make the AI recovery guardrail match prompts that include the pain journal | P2 | High | S | Low–medium | The AI is no longer told that pain data is absent while the same prompt contains the user's pain entries |
| AUD-07 | Use the reps-derived distance consistently in weekly stats and dashboard totals | P2 | Medium | S | Low | Reps-only plans (e.g. `6 × 800 m`) show 4.8 km instead of 0.0 km / "no distance" on `/week`, `/` and in the AI prompt |
| AUD-08 | Reject out-of-range seconds and oversized numbers in race goal inputs | P2 | Medium | S | Low | Typed values such as `4:75` no longer become a different valid goal, and huge numeric input no longer causes a server error |
| AUD-09 | Serialize Strava sync and fetch runs per tenant | P2 | Medium–high | M | Medium | A second sync/fetch trigger is rejected as busy instead of duplicating Strava calls and rate-limit budget |
| AUD-10 | Align the race recency wording with the exponential weighting formula | P3 | Low–medium | S (wording) / M (formula) | Low (wording) / Medium (formula) | The UI no longer calls an e-folding time a "halfwaardetijd" (weight at 42 days is 36.8 %, not 50 %) |
| AUD-11 | Show zone labels and provenance correctly on `/history` and in the training prompt | P3 | Low–medium | S | Low | `/history` shows Dutch zone-method labels instead of raw enum names, and Garmin zones are no longer tagged `[app-schatting]` |

Most significant opportunities:

- **AUD-05** protects the meaning of a confirmed verdict on `/deviations`: GAP-EF is deliberately off by default and
  requires an explicit acknowledgement, but the deviation analysis can still confirm a terrain cause from it without
  consulting the switch or the elevation-quality gate.
- **AUD-06** removes a direct contradiction in the AI prompts for the Belasting and Klachten pages, preserving trust
  in the AI explanation and in the safety rule that pain weighs heavier than scores.
- **AUD-07** and **AUD-08** are small, highly local fixes for incorrect displayed/interpreted values (week distance
  and race goal inputs).
- **AUD-09** closes a concrete per-tenant concurrency gap that already has an established Garmin counterpart.
- **AUD-10** and **AUD-11** are small provenance/label corrections; AUD-10 needs an owner decision about wording
  versus formula.

## 2. Verified improvements

### [AUD-05] Stop using ungated GAP-EF to confirm a terrain cause in deviation explanations

**Status:** Implemented (25 December 2026).

**Priority:** P1

**Category:** Backend / Algorithm / Data quality

**Location:**
- `runner/src/main/kotlin/com/running/analysis/DeviationService.kt` — constructor (l.38–42), `explain()` (l.44–53),
  `report()` (l.59–67), `deviationRun()` (l.76–96, especially `hasGrade` l.90, `steadyEfGap` l.92 and `gapSpeed`
  l.96), shared `config` (l.269).
- `core/src/main/kotlin/com/running/explain/Deviations.kt` — terrain explanation (l.459–481, `CONFIRMED` at
  l.472–475), `gapEfNormal()` / `gapPaceNormal()` (l.696–710).
- `runner/src/main/kotlin/com/running/analysis/PerformanceService.kt` — `compute()` (l.312–319 and l.341).
- `runner/src/main/kotlin/com/running/analysis/TerrainSettings.kt` — default-off switch and acknowledgement
  (l.15–17, l.42–46).
- Related evidence and rules: `core/src/main/kotlin/com/running/strava/analysis/performance/ElevationQuality.kt`
  (`ElevationGate`, `ElevationQuality`), `core/src/test/kotlin/com/running/explain/DeviationsTest.kt` (l.72–82),
  `docs/archive/GAP_improvements.md` (l.14–24), `docs/improvement-plan.md` (l.24–27).

**Current implementation:**
`PerformanceService.compute()` always computes `GradeAdjusted.efGap(...)` for a steady run with a grade stream and
always computes `gap` (`GradeAdjusted.assess(...)` at l.341). Only the elevation assessment and
`gapDistanceMeters` are gated by `terrainOn` (l.312–319). `DeviationService` builds each `DeviationRun` from those
ungated values: `hasGrade = r.ef?.efGap != null || r.gap?.available == true`, `steadyEfGap = r.ef?.efGap`, and
`gapSpeed = r.gap?.takeIf { it.available }?.gapSpeed`. It has no `TerrainSettings` dependency, and the pure
`DeviationDetector` receives no elevation-quality information. `Deviations.kt` then treats a terrain difference
(`terrainDiffers || terrainClassDiffers`) and, if the EF or pace deviation disappears on GAP within the configured
thresholds (l.464–475, 696–710), emits `ExplanationClass.CONFIRMED, Factor.TERRAIN` with text "Op
hellingsgecorrigeerd tempo was je prestatie wel normaal: het hoogteverschil verklaart de afwijking."

**Verified problem:**
This bypasses the app's explicit safeguards around GAP-EF. `TerrainSettings` documents that GAP-EF is not validated
against an independent elevation source and that the user must explicitly acknowledge this before the switch turns
on; the archived safety requirements say that only `HIGH` quality elevation may affect performance verdicts, that
`MEDIUM` is informational and `LOW`/`UNKNOWN` must fall back, and that `GAP_EF` may only be used when the relevant
observations are `HIGH`-quality and eligible. The deviation path calls neither the switch nor `ElevationGate`: a
`CONFIRMED` terrain cause can therefore be shown while the terrain switch is off (the default), and from a noisy or
unassessed elevation stream. `DeviationsTest` l.72–82 demonstrates the existing behaviour: it supplies `efGap` and
`gap` and asserts a confirmed terrain explanation; the test passes no switch flag and no elevation-quality result.
The per-run GAP displays on the run detail page are explicitly allowed by the archived requirements and are not the
subject of this item; a `CONFIRMED` explanation that affects the interpretation of a deviation is a verdict.

**Proposed improvement:**
Thread the existing terrain permission and elevation quality into the deviation decision instead of treating any
grade stream as usable for a confirmed cause:

1. In `DeviationService`, obtain `TerrainSettings.enabled()` (which already requires the acknowledgement) and, for a
   candidate terrain explanation, the existing `ElevationGate` quality for the target and the comparison runs.
   Pass an explicit `terrainConfirmedEligible` / `terrainQuality` signal into `DeviationRun` or the context rather
   than inferring eligibility from `efGap != null`.
2. In `Deviations.kt` l.459–481, allow `ExplanationClass.CONFIRMED` from `gapEfNormal` / `gapPaceNormal` only when
   the switch is on and the relevant elevation assessments are `HIGH`. Otherwise keep the elevation-difference
   sentence as `POSSIBLE` (or state that the elevation data are insufficient to confirm it) exactly as is already
   done when `hasGrade` is false.
3. Do not change the ordinary EF/pace thresholds or the existing run-detail GAP display, and do not enable or
   validate GAP-EF in this change. The switch remains default-off and the deliberate limitation stays intact.

**Why this is genuinely better:**
A "confirmed" cause is a stronger claim than a possible one. Requiring the user's explicit acknowledgement and the
shared elevation-quality gate before GAP-EF can confirm a terrain explanation preserves the meaning of the
confirmed/possible buckets and stops noise from being turned into an authoritative explanation. It aligns
`/deviations` with the same policy already used by `EfIndex.trend`, `PeriodComparisonService` and
`RunComparisonService`, without touching measured data or changing the terrain-switch design.

**Validation:**
- Code trace: `PerformanceService` l.312–319/341 computes GAP values regardless of `terrainOn`; `DeviationService`
  l.90–96 forwards them and has no `TerrainSettings`; `Deviations.kt` l.464–475 confirms on them.
- Existing test: `DeviationsTest` l.72–82 asserts confirmed terrain from GAP-EF/GAP with no switch/quality input.
- Proposed tests: with the switch off and matching GAP values, the result has no `CONFIRMED` `Factor.TERRAIN`
  explanation (and no regression in the ordinary deviation verdict); with the switch on and `LOW`/`MEDIUM`
  elevation, still no confirmed terrain; with the switch on and `HIGH` elevation for target and comparables, the
  existing confirmed behaviour is preserved; with no usable grade data, the existing possible explanation remains.
  Run `:core:test` and `:runner:test` and add a `TerrainSettingsTest`-style consistency case.

**Risk and complexity:**
Medium. The main work is plumbing the existing switch/quality into the deviation path without recomputing expensive
elevation assessments unnecessarily; only compute the quality assessment when the switch is on. Existing tests that
expect a confirmed terrain explanation must be updated to state the eligible conditions explicitly. No schema,
stored data or ordinary-EF calculation changes. The wording of the possible explanation should remain careful: it
must not claim that terrain is ruled out when quality is insufficient.

**Acceptance criteria:**
1. A deviation with terrain differences and GAP-EF/GAP values that would previously match does not produce
   `ExplanationClass.CONFIRMED` `Factor.TERRAIN` while the terrain switch is off or unacknowledged.
2. With the switch on, non-`HIGH` elevation quality never produces a confirmed terrain explanation; with `HIGH`
   quality for the target and the comparison runs, the confirmed explanation still appears as before.
3. Missing grade data keeps the current possible/limitation wording.
4. The run-detail GAP displays, the deliberate limitation on GAP-EF validation and all ordinary deviation thresholds
   are unchanged; existing and new tests pass.

---

### [AUD-06] Make the AI recovery guardrail match prompts that include the pain journal

**Status:** Implemented (25 December 2026).

**Priority:** P2

**Category:** Backend / AI prompt / Data integrity

**Location:**
- `runner/src/main/kotlin/com/running/analysis/AiAnalysisService.kt` — `guardrailsBlock()` (l.115–124, claim at
  l.118–120).
- `runner/src/main/kotlin/com/running/analysis/PagePromptService.kt` — Belasting prompt (l.309–348, pain summary
  at l.340, `withRecovery = true` at l.347), Klachten prompt (l.548–575, pain log at l.561–570, safety sentence at
  l.572, `withRecovery = true` at l.574), and the other recovery-enabled pages at l.379, 391 and 545.
- `runner/src/main/kotlin/com/running/analysis/AiAnalysisService.kt` — provenance tag definitions (l.82–84).
- Existing tests: `runner/src/test/kotlin/com/running/analysis/AiPromptTest.kt` (l.120–129 and 166–191).
- Documentation: `docs/ai-integration.md` (l.138–140).

**Current implementation:**
`AiAnalysisService.guardrailsBlock(withLaps, withRecovery)` emits, whenever `withRecovery` is true:

> "- Baseer je enkel op de data hieronder. Deze data bevat GEEN weer, ziekte, pijn/klachten, gevoel (RPE), voeding,
> schoenen, lactaat- of VO2max-metingen, tenzij de gebruiker die zelf in de opmerkingen vermeldt."

`PagePromptService` passes `withRecovery = true` for Belasting, Reactie op training, Herstel, Wedstrijd and
Klachten. On Belasting, the body adds `Klachten in de laatste twee weken: ${it.summary}` when the pain summary is
present (l.340). On the Klachten page, the body is built from the user's pain journal (l.552–570) and ends with
"Pijn of klachten wegen zwaarder dan elke score." (l.572).

**Verified problem:**
The same prompt simultaneously tells the model that the data contain **no** pain/klachten and supplies pain entries
from the user's journal. The guardrail also instructs the model to say "niet bepaalbaar uit deze data" when a
conclusion depends on absent data, which can cause it to ignore or deny the embedded pain data on the very pages
whose purpose is to explain it (without diagnosing). This was verified directly from the prompt-building code; the
existing tests only check the generic `wrapPagePrompt` wording (`AiPromptTest` l.120–129) and the default/recovery
guardrail strings (l.166–191), not the Belasting or Klachten page prompts. `docs/ai-integration.md` l.138–140
explicitly says recovery prompts contain health data and that Pijn (Klachten) is included.

**Proposed improvement:**
Make the guardrail conditional on the actual contents of the prompt rather than using `withRecovery` alone as a proxy
for "no pain data":

1. Replace or extend the boolean with explicit flags, for example `includesPain: Boolean` (or a small
   `PromptFacts` set), and pass `p.pain != null` for Belasting and `true` for Klachten.
2. When pain data are included, state that the prompt contains entries from the user's own pain journal, that they
   are user-reported, and that the app/AI must not diagnose or predict injury. Keep the "GEEN ... pijn/klachten"
   wording only for prompts that really contain none (including the default prompt without recovery).
3. Keep the existing recovery caveats about Garmin estimates and the instruction that conclusions about injury,
   illness or readiness are not determinable from these data, but do not tell the model that pain is absent when it
   is present.
4. Update `AiPromptTest` and add page-prompt tests for Belasting with a pain summary and for Klachten; update the
   documentation if the guardrail text changes.

**Why this is genuinely better:**
The model receives truthful instructions and can use the pain journal while still staying within the no-diagnosis
safety boundary. The Daily Advisor remains the only training-decision authority; this change only corrects the
explanation prompt and does not change recommendations, data or provenance.

**Validation:**
- Code trace of `AiAnalysisService.kt` l.118–120 and `PagePromptService.kt` l.340/347 and l.548–574 shows the
  contradiction.
- Proposed tests: a Belasting prompt with a non-empty pain summary contains the pain summary and does **not**
  contain the "GEEN ... pijn/klachten" claim; a Klachten prompt contains the journal entries, the "Pijn of klachten
  wegen zwaarder..." sentence and no absence claim; the default prompt and a recovery prompt without pain data keep
  the current "GEEN ... pijn/klachten" guardrail; the existing recovery provenance wording remains. Run
  `:runner:test`.

**Risk and complexity:**
Low–medium. Prompt text is covered by string assertions, so tests and docs need to be updated together. No algorithm,
schema, Daily Advisor rule or stored data changes. The main risk is leaving another page using `withRecovery = true`
with an inaccurate statement; the explicit flag makes that auditable.

**Acceptance criteria:**
1. No generated prompt contains both a "GEEN ... pijn/klachten"claim and pain-journal content; in particular
   Belasting with a pain summary and Klachten never make the absence claim.
2. Prompts without pain data still state that pain/klachten are absent, and still distinguish measured, calculated
   and estimated recovery values.
3. The Klachten prompt retains the non-diagnostic safety text and does not turn the AI into a training-decision
   authority.
4. `AiPromptTest` and new page-prompt tests pass; `docs/ai-integration.md` remains accurate.

---

### [AUD-07] Use the reps-derived distance consistently in weekly stats and dashboard totals

**Status:** Implemented (25 December 2026).

**Priority:** P2

**Category:** Backend / Algorithm / Frontend data consistency

**Location:**
- `core/src/main/kotlin/com/running/plan/Plan.kt` — `PlannedSession.plannedDistanceKm` (l.176–184) and
  `Plan.totals()` (l.410–427).
- `core/src/main/kotlin/com/running/coach/WeeklyPlan.kt` — `WeeklyStats.plannedKm` (l.74–89) and `stats()`
  (l.556–580, raw `distanceKm` at l.576).
- `runner/src/main/kotlin/com/running/analysis/DashboardPage.kt` — `weekTotals()` (l.458–505, `missingDistance` at
  l.465–468 using raw `distanceKm`) and the day title/`planText()` (l.522, l.530–534).
- `runner/src/main/kotlin/com/running/analysis/WeeklyPageBuilder.kt` — week stat subtitle (l.184–196, `plannedKm`
  at l.192) and day plan line (l.274).
- `runner/src/main/kotlin/com/running/analysis/AiAnalysisService.kt` — week prompt "Je eigen plan" (l.454).
- Tests: `core/src/test/kotlin/com/running/strava/analysis/TrainingAnalysisExtraTest.kt` (l.183–195, `6 × 800 m`
  gives `plannedDistanceKm == 4.8`), `runner/src/test/kotlin/com/running/analysis/PlanControllerTest.kt`
  (l.154–158), `runner/src/test/kotlin/com/running/analysis/WeeklyPlanningServiceTest.kt` (l.192–199, only an
  explicit 10.0 km plan is tested).

**Current implementation:**
`PlannedSession.plannedDistanceKm` is the single documented rule: the explicit distance if filled in, otherwise the
distance covered by the repetitions (`6 × 800 m` = 4.8 km, without inflating it with warm-up/cool-down). It is used
by `Plan.totals()`, the plan page, the weekly day line (`WeeklyPageBuilder` l.274) and the training assessment. But
`WeeklyPlan.stats()` sums `days.sumOf { it.plan?.distanceKm ?: 0.0 }`, i.e. the raw nullable field only. In the same
way, `DashboardPage.weekTotals()` marks a day as missing distance whenever `p.distanceKm == null` and its title
helper uses raw `distanceKm`.

**Verified problem:**
For a reps-only plan such as `PlannedSession(kind = INTERVAL, distanceKm = null, steps = [6 × 800 m])`,
`plannedDistanceKm` is 4.8 (confirmed by the existing tests/assertions above), yet `WeeklyStats.plannedKm` is 0.0.
Consequences verified in the code:

- `/week`'s "Afstand" tile shows "geen afstand in je plan" (or another fallback subtitle) instead of
  "eigen plan: 4,8 km" (`WeeklyPageBuilder.kt` l.191–195), although the same day line already shows the plan with
  4.8 km (l.274).
- The week AI prompt says "Je eigen plan: 0,0 km in deze periode" (`AiAnalysisService.kt` l.454).
- The dashboard `weekTotals()` gets `planned = 0.0`, so it omits the planned total, remaining kilometres and progress
  bar; even after correcting the stats, its `missingDistance` check on raw `distanceKm` would still flag the same
  plan as missing distance and suppress the total unless fixed together.

This is not a cosmetic difference: the app contradicts itself about whether the user has a known planned distance
for the week, and the dashboard/AI prompt omit a real plan.

**Proposed improvement:**
Use `plannedDistanceKm` everywhere the planned distance is needed:

1. Change `WeeklyPlan.stats()` l.576 to sum `it.plan?.plannedDistanceKm ?: 0.0` (rest days with null contribute
   zero, as now).
2. Change `DashboardPage.weekTotals()` `missingDistance` to check `p.plannedDistanceKm == null` instead of raw
   `p.distanceKm`, and use `plannedDistanceKm` where the day title/`planText()` displays a planned distance.
3. Keep the existing `Plan.totals()` and `WeeklyPageBuilder` day line behaviour; do not introduce a second distance
   rule. Consider a small helper on `PlannedSession` or reuse the existing property everywhere.
4. Add regression tests with a reps-only interval plan: weekly stats `plannedKm == 4.8`, dashboard totals show
   planned 4.8 km/progress instead of hiding them, and explicit-distance plans/rest days behave as before.

**Why this is genuinely better:**
The plan page, `/week`, the dashboard and the AI week prompt will agree on the planned distance for every plan,
including interval sessions entered as repetitions. It removes a false "no distance" state and makes the existing
fallback rule (`PlannedSession.plannedDistanceKm`) the single source of truth rather than duplicating it in three
places.

**Validation:**
- Code trace: `Plan.kt` l.179–184 documents and implements the fallback; `TrainingAnalysisExtraTest` l.185–194 and
  `PlanControllerTest` l.154–158 assert `4.8`/`3.6` for reps-only plans; `WeeklyPlan.kt` l.576 and `DashboardPage`
  l.465–468 use the raw nullable value instead.
- Proposed tests: add a `WeeklyPlanningServiceTest` case with a reps-based `PlannedSession` (steps with
  `6 × 800 m`) and assert `stats.plannedKm == 4.8`; add a dashboard/page-builder test for the same plan and assert
  the planned total is shown; check existing explicit-distance tests remain unchanged. Run `:core:test` and
  `:runner:test`.

**Risk and complexity:**
Low. The change only replaces raw-field reads with the existing fallback property in the weekly stats/dashboard
display paths. There is no schema or calculation change to the underlying training data. The main check is that
persisted `PlannedSession` rows loaded by the weekly planner contain their `steps` (already required by the plan page
and existing tests); if a legacy row has no steps and no distance, `plannedDistanceKm` remains null/zero as before.

**Acceptance criteria:**
1. In `/week`, the "Afstand" stat and its subtitle report the same planned distance as the day's plan line for
   reps-only plans.
2. The dashboard shows the planned total and progress for a reps-only plan instead of hiding them or claiming a
   missing distance.
3. The AI week prompt reports the same non-zero planned distance as the plan page.
4. Plans with explicit distances and plans with no distance keep their current behaviour; `:core:test` and
   `:runner:test` pass with the new regression tests.

---

### [AUD-08] Reject out-of-range seconds and oversized numbers in race goal inputs

**Status:** Implemented (25 December 2026).

**Priority:** P2

**Category:** Backend / Input validation

**Location:**
- `runner/src/main/kotlin/com/running/analysis/RacePage.kt` — `RaceFmt.parseTime()` (l.60–72) and
  `RaceFmt.parsePaceKm()` (l.74–85).
- `runner/src/main/kotlin/com/running/frontend/RaceController.kt` — `readGoal()` (l.251–277), called by
  `addGoal()` (`POST /race/goal`, l.197–219) and `editGoal()` (`POST /race/goal/{id}`, l.221–249).
- `runner/src/main/resources/templates/fragments.html` — goal form inputs (l.318–350; `target` l.340, `pace`
  l.344; no server-side or `maxlength` limit).
- Existing test: `runner/src/test/kotlin/com/running/analysis/RaceServiceTest.kt` (l.222–231; only a few valid
  and empty cases for `parseTime`, no `parsePaceKm` tests and no out-of-range component tests).

**Current implementation:**
`parseTime` splits on `:`, accepts 1–3 all-digit parts, converts every part with `toInt()`, computes the total and
returns it when it lies in `60..43200`. `parsePaceKm` requires exactly two all-digit parts, computes
`minutes * 60 + seconds`, and accepts `120..900`. Neither method checks that a minute/second component is below 60;
both use `toInt()`, which throws on an oversized numeric string.

**Verified problem:**
Compiled probe results from the audit copy (`/tmp/opencode/auditprobe` classes and Java 23):

- `parsePaceKm("4:75") = 315.0`, identical to `parsePaceKm("5:15") = 315.0`; an impossible seconds field is silently
  interpreted as a different valid pace and can be stored as the race goal.
- `parseTime("0:60") = 60`, `parseTime("4:75") = 315`, `parseTime("1:99:99") = 9639`; impossible minute/second
  values are accepted and normalize to another time.
- `parseTime("99999999999999999999")` and `parsePaceKm("99999999999999999999:30")` throw
  `java.lang.NumberFormatException`.

`RaceController.readGoal()` calls both parsers directly with no `try/catch`; no `@ExceptionHandler` for this path was
found in the controllers. The form has no `maxlength` on `target` or `pace` (and client-side limits would not protect
direct POSTs anyway). A malformed goal can therefore either be stored as a different valid goal or produce a server
error instead of the existing friendly flash message ("Het doeltempo begrijp ik niet..." / "De doeltijd begrijp ik
niet...").

**Proposed improvement:**
Make the parsers validate components and parse without exceptions:

1. For `parseTime`: keep 1-part input as minutes; for 2-part `m:s` require `0 <= s <= 59`; for 3-part `h:m:s` require
   `0 <= m <= 59` and `0 <= s <= 59`; retain the overall `60..43200` bound. Keep the existing accepted formats
   (`19:00`, `1:45:00`, `20`).
2. For `parsePaceKm`: require `0 <= s <= 59` and an overall minute value from 2 to 15 (`2:00` through `15:00`
   inclusive); reject `15:01` and values outside `120..900` as before.
3. Use `toIntOrNull()` (or a length check plus `toIntOrNull()`) for every component and return `null` on overflow;
   do not let a huge numeric string reach an uncaught exception. The controller's existing null handling then shows
   the user-facing validation message for both add and edit.
4. Add unit tests for `parseTime` (`0:60`, `4:75`, `1:99:99`, huge input), `parsePaceKm` (`4:75`, `5:60`, `15:00`,
   `15:01`, `2:00`, huge input) and a controller/redirect test if one exists for goal saving.

**Why this is genuinely better:**
A typo such as `4:75` is rejected with an explanation instead of becoming a valid but unintended goal; oversized input
returns a normal validation error instead of an HTTP 500. Existing valid inputs and the cross-check between target
time and pace in `readGoal` remain unchanged.

**Validation:**
- Probe results above reproduce all three bad outcomes on the compiled classes; `RaceController` l.260–261 shows the
  unguarded parser calls.
- Proposed tests cover every component boundary and overflow; `RaceServiceTest` l.222–231 is extended, not replaced.
  Run `:runner:test` and `:core:test`.

**Risk and complexity:**
Low. Only invalid/edge inputs change; valid inputs and stored formats remain identical. The main care point is to
preserve all currently valid formats (`19:00`, `1:45:00`, minutes-only `20`) and the inclusive `15:00` pace boundary.
No schema or UI redesign is needed.

**Acceptance criteria:**
1. Any minute or second field outside `0..59` is rejected by `parseTime`/`parsePaceKm` with `null`, and the existing
   controller flash error is shown.
2. Giant numeric input returns `null` and never throws; `POST /race/goal` and `POST /race/goal/{id}` return the
   normal error redirect, not a server error.
3. Valid formats and boundaries still parse to the same values; `parsePaceKm("4:75")` and `parseTime("0:60")` are
   rejected; tests cover both parsers.

---

### [AUD-09] Serialize Strava sync and fetch runs per tenant

**Status:** Implemented (25 December 2026).

**Priority:** P2

**Category:** Backend / Reliability / Concurrency

**Location:**
- `core/src/main/kotlin/com/running/strava/usecase/sync/impl/SyncStravaDataImpl.kt` — `sync()` (l.30–158).
- `core/src/main/kotlin/com/running/strava/usecase/fetch/impl/FetchAllHistoricalDataImpl.kt` — `execute()`
  (l.20–78); `FetchRemainingDataImpl.kt` — `execute()` (l.20–98).
- `runner/src/main/kotlin/com/running/frontend/FrontendController.kt` — `/sync` (l.496–506), `/fetch-all`
  (l.508–517), `/fetch-remaining` (l.519–529), plus the backfill endpoints (l.531–559).
- `runner/src/main/kotlin/com/running/frontend/RaceController.kt` — `/race/strava-recheck` (l.294–311, calls
  `syncStravaData.executeFull()`).
- `runner/src/main/kotlin/com/running/strava/scheduler/StravaSyncScheduler.kt` — cron and startup jobs (l.35–79).
- `runner/src/main/kotlin/com/running/config/AppConfig.kt` — singleton use-case beans (l.57–73).
- `core/src/main/kotlin/com/running/strava/domain/SyncStatus.kt` — `isSyncing` (l.9); only mapped in
  `runner/src/main/kotlin/com/running/strava/db/ActivityRepositoryImpl.kt` (l.163–171), never used as a lock.
- Existing counterpart to reuse: `runner/src/main/kotlin/com/running/garmin/adapter/GarminSyncCoordinator.kt`
  (l.20–47: per-tenant `AtomicBoolean`, `BUSY` outcome, no HTTP call on a second trigger).

**Current implementation:**
The Strava sync, fetch-all, fetch-remaining and recheck use cases are stateless singletons invoked from HTTP
request threads and from the scheduler/startup job. None has a server-side per-tenant single-flight guard. The
browser-side `data-loading` script disables buttons only in the current document after submit
(`static/js/rc.js` l.702–711), which does not prevent a second tab, a direct POST, a scheduler run or a startup sync
from entering at the same time. `SyncStatus.isSyncing` exists but is never set or checked for this purpose. By
contrast, Garmin already uses `GarminSyncCoordinator` with a per-tenant `AtomicBoolean`, returning `BUSY` without
making an HTTP call for a concurrent trigger.

**Verified problem:**
A standalone concurrency probe (`/tmp/opencode/auditprobe/ConcurrentSyncProbe.java`, using dynamic proxies for the
three ports and no real API/database) started two `SyncStravaDataImpl.execute()` calls concurrently. Both threads
entered `getAthleteActivities` before either finished: the probe reported
`both sync runs entered getAthleteActivities concurrently = true` and `max simultaneous getAthleteActivities = 2`.
In the real app that means duplicate Strava list/detail/stream calls, double rate-limit consumption, and
overlapping writes for the same activities; `FetchAllHistoricalDataImpl` additionally fetches detail and streams for
every activity on every page, so a duplicate trigger is especially expensive. This is a verified concurrency gap, not
a reproduced data-corruption incident; no claim is made that a particular corruption has already occurred.

**Proposed improvement:**
Add a small Strava coordinator analogous to `GarminSyncCoordinator`, keyed per tenant:

1. Keep a `ConcurrentHashMap<TenantKey<...> or String, AtomicBoolean>` (per tenant, not global, so one tenant's long
   fetch does not block another) and acquire with `compareAndSet(false, true)` before entering any Strava
   sync/fetch/recheck operation; release in `finally`.
2. Wrap `/sync`, `/fetch-all`, `/fetch-remaining`, `/race/strava-recheck` and the scheduler/startup path (and the
   Strava backfill endpoints if they call the same API) so a second concurrent trigger returns a `BUSY` result.
   Controllers show a short Dutch flash message ("Strava is al bezig...") and the scheduler logs and skips without
   queueing a duplicate. No Strava HTTP call or DB write occurs on the busy path.
3. Keep endpoints synchronous and their existing responses unchanged for the normal (single-run) path. Use the
   existing tenant context; no persistent schema flag is needed.
4. Add tests with a blocking fake API: two threads start one sync each, one reaches the API and the other returns
   busy with zero API calls; different tenants may run concurrently; exceptions release the flag; scheduler honours
   the same guard; existing sync/fetch tests pass.

**Why this is genuinely better:**
It makes sync idempotent from the user's perspective, protects the Strava rate-limit budget, and avoids interleaved
writes under normal multi-trigger situations (double tab, manual click during scheduler/startup, recheck during
sync). It follows the proven Garmin pattern instead of introducing a new persistence mechanism or changing the sync
algorithm.

**Validation:**
- Reproduced concurrent entry with `ConcurrentSyncProbe` on the compiled classes; code trace shows no lock in
  `SyncStravaDataImpl`, `FetchAllHistoricalDataImpl`, `FetchRemainingDataImpl`, the controllers or the scheduler, and
  shows `GarminSyncCoordinator` as the existing per-tenant pattern.
- Proposed tests use the same blocking-proxy technique plus existing `SyncStravaDataImpl`/`Fetch*` tests; run
  `:core:test` and `:runner:test`.

**Risk and complexity:**
Medium. Every Strava entry point must be routed through the guard or a concurrent path remains; the normal path and
error handling must remain unchanged. The lock is per tenant and in-memory, so a process restart releases it
naturally, matching the Garmin coordinator. Feedback for a busy request should be user-friendly and the scheduler
must log once rather than retrying in a tight loop. No data/schema change.

**Acceptance criteria:**
1. While a Strava sync/fetch/recheck is running for tenant A, a second trigger for tenant A returns a busy response
   and performs no Strava API call and no DB write.
2. Tenant B can still run its own Strava operation concurrently with tenant A.
3. The scheduler and startup sync respect the same guard and do not duplicate a running operation; the flag is
   released after both success and failure.
4. Existing single-run sync/fetch/backfill behaviour and tests are unchanged.

---

### [AUD-10] Align the race recency wording with the exponential weighting formula

**Status:** Implemented (25 December 2026).

**Priority:** P3

**Category:** Algorithm / Wording

**Location:**
- `core/src/main/kotlin/com/running/strava/analysis/Models.kt` — `Model` (l.149–156) and recency weighting
  (l.188: `exp(-ageDays / halfLifeDays)`).
- `core/src/main/kotlin/com/running/race/Model.kt` — default `halfLifeDays` (l.20), `predictor` (l.31), config
  wiring (l.111, 131), exponent fit recency (l.165–166).
- `core/src/main/kotlin/com/running/race/Race.kt` — `recencyHalfLifeDays = 42.0` (l.32) and
  `exponentHalfLifeDays = 120.0` (l.42).
- `runner/src/main/kotlin/com/running/analysis/RacePage.kt` — UI text "halfwaardetijd 42 dagen" (l.301–302).
- Test: `core/src/test/kotlin/com/running/race/ModelTest.kt` (l.28–38; recency test with anchors at 120 and 10
  days, which does not pin the weight at 42 days).

**Current implementation:**
An anchor's recency weight is `exp(-ageDays / halfLifeDays)` with the default `halfLifeDays = 42.0`. The race page
when recency weighting is chosen says: "Model: recentere ankers wegen zwaarder (halfwaardetijd 42 dagen)."

**Verified problem:**
`exp(-age / 42)` is an exponential decay with time constant 42 days, not a half-life of 42 days. At age 42 days the
weight is `exp(-1) = 0.3679` (36.8 %), whereas a true half-life of 42 days would give 0.5; the weight reaches 0.5 at
about 29.1 days. The UI label is mathematically wrong for the implemented formula, and the code/config comments use
the same "half-life" name (`halfLifeDays`). The existing test only checks that the newer anchor wins the weighted
median for ages 120 and 10; it does not verify the weight at the stated half-life. The choice between wording and
formula is the owner's intent: the current code may be intended to use an e-folding time and only need a truthful
label, or the intent may have been a true half-life.

**Proposed improvement:**
Treat this as an explicit wording/formula decision rather than silently changing the model:

- **Safe default (wording only, no prediction change):** change the UI sentence to describe the implemented
  behaviour, e.g. "tijdconstante (e-voudtijd) van 42 dagen: het gewicht daalt exponentieel en is na 42 dagen nog
  ongeveer 37 %", and update the KDoc/comment/config naming so code and UI agree. Keep predictions and tests
  unchanged.
- **If a true half-life was intended:** change the weighting to `exp(-ln(2) * ageDays / halfLifeDays)` (and the
  exponent-fit recency factor similarly), then re-run the walk-forward model-selection tests and historical
  validation before accepting changed predictions. Do not make this formula change as part of a wording cleanup.
- Add a small test that pins the weight or the displayed statement, so the mismatch cannot return.

**Why this is genuinely better:**
The user sees an accurate description of how older races are weighted, or the chosen formula genuinely matches the
word "halfwaardetijd". It removes a subtle statistical misstatement without claiming improved prediction accuracy.

**Validation:**
- Code trace: `Models.kt` l.188 implements `exp(-ageDays / halfLifeDays)`; `RacePage.kt` l.302 labels it
  "halfwaardetijd"; `ModelTest` l.35–36 uses the model without checking the 42-day weight.
- Mathematical check: `exp(-1) ≈ 0.3679`; solve `exp(-t/42) = 0.5` for `t = 42 ln 2 ≈ 29.1`.
- Proposed tests: for a weight-focused test, assert the chosen formula's weight at 42 days (0.3679 if wording-only,
  0.5 if true half-life); a page-text test asserts the UI wording. Run `:core:test` and `:runner:test`.

**Risk and complexity:**
Low for wording-only; medium for changing the formula (it changes anchor weights, potentially model selection and
predicted times, and must be revalidated walk-forward rather than assumed better). Effort is S for wording, M for
formula plus validation.

**Acceptance criteria:**
1. The race page no longer calls the implemented `exp(-age/42)` weighting a half-life, or the implemented formula is
   changed to a true half-life at 42 days.
2. The code KDoc/comment, configuration name or documentation and UI use consistent terminology.
3. A test pins the chosen weight behaviour; if the formula changes, the walk-forward/model tests and documented
   validation are updated and pass; no unvalidated accuracy claim is made.

---

### [AUD-11] Show zone labels and provenance correctly on `/history` and in the training prompt

**Status:** Implemented (25 December 2026).

**Priority:** P3

**Category:** Frontend / UI/UX / Data provenance

**Location:**
- `runner/src/main/kotlin/com/running/analysis/DailySnapshotService.kt` — stored snapshot field
  `zoneMethod = physiology.zoneMethod?.name` (l.178).
- `runner/src/main/kotlin/com/running/analysis/DailySnapshotPage.kt` — history view construction
  (l.261–267; raw enum name at l.263).
- `core/src/main/kotlin/com/running/physiology/PhysiologyZones.kt` — `ZoneMethod` labels (l.9–14) and
  `HrZoneView` source strings (l.107–112).
- `runner/src/main/resources/templates/history.html` — profile/zones table rendering (l.171–184).
- `runner/src/main/kotlin/com/running/analysis/PagePromptService.kt` — training prompt zone header (l.247) and
  `zoneBlock()` (l.284–305).
- `runner/src/main/kotlin/com/running/analysis/AiAnalysisService.kt` — provenance tags (l.82–84).
- Tests: `runner/src/test/kotlin/com/running/analysis/DailySnapshotServiceTest.kt` (l.549, only
  `zoneMethod = null`), `AiPromptTest.kt` (no zone-source assertion on the training prompt).

**Current implementation:**
The daily snapshot stores the enum constant name (`AUTO`, `GARMIN`, `PCT_MAX`, `KARVONEN`), and
`DailySnapshotPage` converts it back to `.name` before displaying it in the history table's "Methode zones" row.
The enum already has Dutch `label`/`shortLabel` values, and `ZoneMethod.parse(...)` already exists for safe lookup.
For the training-page prompt, `PagePromptService` writes a hardcoded section title "Zones die de app gebruikt
`[app-schatting]`:" before calling `zoneBlock()`. Inside that block the HR line prints the actual method/source
(e.g. "Garmin-zones (hardlopen), zoals Garmin ze nu instelt" when Garmin zones are used) and pace zones come from
the app's critical-speed model.

**Verified problem:**
Two user-facing provenance/label defects were verified in the code and templates:

1. On `/history`, a stored `PCT_MAX` is rendered as `PCT_MAX`, a stored `KARVONEN` as `KARVONEN`, etc., instead of
   the existing Dutch labels ("% van de max-HR", "Karvonen (hartslagreserve)", ...). This exposes an internal enum
   identifier in the UI and violates the plain-Dutch UI rule.
2. The training prompt labels the whole zone block `[app-schatting]` even when `hr.source` is a Garmin setting. The
   prompt's own provenance definition reserves `[app-schatting]` for an app heuristic ("NIET gemeten en NIET
   wetenschappelijk gevalideerd"), while Garmin zones are Garmin's configuration; the prompt simultaneously says the
   source is Garmin. The AI receives contradictory provenance labels.

**Proposed improvement:**
- In `DailySnapshotPage`, map the stored method name through the existing `ZoneMethod.parse(...)` and render its
  Dutch label (falling back to the raw stored string only for unknown legacy values), keeping the stored enum name
  unchanged for compatibility. Adjust the row/help text if needed so the method and source remain distinct.
- In `PagePromptService`, remove the hardcoded global `[app-schatting]` tag from the section header at l.247 and
  label each zone set according to its actual source: Garmin HR zones keep their Garmin source text (and the
  appropriate existing provenance tag if one is required), while app `% max-HR`/Karvonen/pace zones remain
  `[app-schatting]`. The prompt's existing tag definitions stay the single convention.
- Add tests: a `DailySnapshotPage` builder test with `zoneMethod = ZoneMethod.PCT_MAX.name` asserts the Dutch label
  (not `PCT_MAX`); a prompt test with Garmin zones asserts the block does not label Garmin zones as an app estimate
  and that app zones still do. Update tests if the existing header string is asserted.

**Why this is genuinely better:**
The history page uses the same labels as the physiology page and reads naturally; the AI prompt gives the model
consistent provenance information, preserving the measured/calculated/estimated distinction. No stored snapshot is
migrated and no recalculation occurs.

**Validation:**
- Code trace: `DailySnapshotService.kt` l.178 stores `.name`; `DailySnapshotPage.kt` l.263 displays `.name`;
  `PhysiologyZones.kt` l.9–14 provides labels; `PagePromptService.kt` l.247 hardcodes the tag and l.293 prints the
  actual source; `AiAnalysisService.kt` l.82–84 defines the tag meanings.
- Proposed tests as above; run `:core:test` and `:runner:test`. Also inspect a Garmin-zone and an app-zone snapshot in
  `/history` and the training prompt text during implementation.

**Risk and complexity:**
Low. Display/prompt text only; stored snapshots remain unchanged and old saved enum names still resolve. The main
care is choosing the correct existing provenance tag for Garmin settings rather than inventing a new one.

**Acceptance criteria:**
1. `/history` shows a Dutch zone-method label such as "% van de max-HR" or "Karvonen (hartslagreserve)" for stored
   method names and does not expose `PCT_MAX`/`KARVONEN`/`GARMIN`/`AUTO`.
2. The training prompt no longer calls Garmin-provided HR zones `[app-schatting]`; each zone set is labelled with its
   actual source, while app-estimated zones remain marked as estimates.
3. Stored snapshot serialization is unchanged and unknown legacy values still fall back safely; tests pass.

## 3. Backend and algorithm findings

The new backend/algorithm findings are AUD-05 (deviation terrain confirmation bypassing the GAP-EF switch/quality
gate), AUD-06 (AI guardrail contradicting embedded pain data), AUD-07 (planned-distance fallback not used in weekly
stats/dashboard), AUD-08 (race goal parser boundaries and overflow), AUD-09 (no per-tenant Strava single-flight)
and AUD-10 (recency terminology versus formula). AUD-11 is primarily a provenance/label issue with a backend prompt
component.

Areas checked without a new finding in this pass: the recovery/load arithmetic and provenance paths, the shared
Daily Advisor recommendation order, EF formula and trend statistics, Patterns comparability/Holm correction,
Effects residualisation, TOST, PerformanceText windows, terrain pacing and elevation gating in the surfaces that
already use it, RaceWeek.loadPct, PredictionLog sign, Calendar hero, `Plan.kt` totals, GarminSyncCoordinator's
per-tenant guard, terrain switch default/acknowledgement and the race pace form cross-check. The Daily Advisor
remains the only daily training-decision authority; none of the proposals introduces a competing decision engine or
changes measured data.

## 4. Frontend and UX findings

- **AUD-11 (P3):** `/history` exposes raw enum names for the zone method, and the training prompt mislabels Garmin
  zones as `[app-schatting]`; both are direct code/template findings and have no browser-only dependency.
- **AUD-07 (P2)** and **AUD-08 (P2)** also have visible effects: wrong/missing planned distance on the week and
  dashboard, and unfriendly validation for malformed race goals. Their fixes are primarily backend/data-flow changes.
- No visual redesign, responsive-layout finding or new chart change was verified in this pass. As stated in the
  scope note, no browser session was run, so no claim is made about layout at named viewports or theme combinations;
  browser-only observations remain unverified and are listed under excluded findings.

## 5. Dependencies and implementation order

The seven improvements are independent of each other; no item is a prerequisite for another. Suggested order by
value, effort and risk:

1. **AUD-08** — small, isolated parser hardening; adds regression tests and removes a server-error path.
2. **AUD-07** — small consistency fix in weekly stats and dashboard totals; visible correction with low risk.
3. **AUD-06** — small prompt/flag correction with prompt tests; preserves the existing non-diagnostic guardrails.
4. **AUD-11** — small label/provenance cleanup on `/history` and the training prompt.
5. **AUD-05** — medium backend change; decide the exact elevation-quality handoff into `DeviationService`/core,
   add the gating tests, and keep the run-detail GAP displays untouched.
6. **AUD-09** — medium concurrency change; introduce the per-tenant Strava coordinator and test busy/tenant paths.
7. **AUD-10** — owner decision first: use the wording-only correction immediately if no model change is requested,
   or schedule the formula change and walk-forward revalidation separately.

After the changes, run the full `:core:test` and `:runner:test` suites on Java 23, then repeat the historical/probe
checks for AUD-05 and AUD-10 and the prompt snapshots for AUD-06/AUD-11.

## 6. Explicitly excluded findings

- **Already implemented work:** AUD-01 to AUD-04 (23 December 2026) and IMP-01 to IMP-06 were verified as implemented
  in the current code and were not re-reported.
- **Deliberate limitations in `docs/improvement-plan.md` §2:** GAP-EF validation/terrain-aware race pacing (beyond
  enforcing the existing switch and quality gate in AUD-05), temperature/weather, course-profile/GPX pacing,
  critical-speed validation gate, marathon extrapolation from half-marathon anchors, moving planned sessions and
  weekly snapshots/replay, terrain classification and the multi-user launch checklist remain deliberately as
  documented and are not defects.
- **`%s` formatting concern (not a bug):** checked the `.format(NL, ...)` calls in `RecoveryLoad.kt` and
  `Deviations.kt`; these call Kotlin's `String.format(locale, ...)` extension with `Locale.NL` (nl-BE) first, so
  placeholders receive the intended arguments. No rendered-text defect was found and no item was raised.
- **`RaceReadiness.condition` aggregation:** probe results `(1,0)`/`(0,1)` → neutral ("gemengd beeld"), `(2,0)` →
  FOR, `(0,2)`/`(2,2)` → AGAINST and `(0,0)` → neutral were verified. The conservative aggregation is shared by the
  race page and daily advice; no product rule or test identified it as a defect, so no change is proposed.
- **Physiology 28-day window:** `Physiology.kt:229`'s `isAfter(today.minusDays(28))` together with the inclusive
  upper bound covers 28 calendar dates including today (e.g. 28 November–25 December), so the suspected off-by-one
  was not a defect.
- **Snapshot provenance labels:** the pain journal is stored as `SnapshotProvenance.ESTIMATED` and max HR/resting
  HR (Garmin setting)/critical speed use `ESTIMATED` (`DailySnapshotService.kt:90–99, 246–262`); the badge helper
  includes "of door jou ingevuld" and this may be an intentional convention. Only the unambiguous raw enum label is
  reported (AUD-11); the ESTIMATED decisions need owner confirmation before being called defects.
- **Herstel `[gemeten]`/`[berekend]` prompt tags:** observed in `RecoveryText.kt`/`PagePromptService.kt`; could be
  the intended convention for recovery text. Not reported without owner confirmation.
- **Garmin overlay wording, "Verval" wording, dashboard timezone and responsive/visual checks:** browser verification
  was not performed in this pass; `performance.html:246` still uses the column header "Verval over de reps" while
  `docs/ui-guidelines.md:110` gives "Verval" → "1,6 % trager" as an example of wording changes, and
  `DashboardPage.kt:203` uses `ZoneId.systemDefault()` while deploy sets `TZ=Europe/Brussels`. These need a browser
  check and/or owner wording confirmation and were not listed as verified improvements.
- **Minor observations not turned into items:** the training prompt's four-week window uses
  `day.minusDays(27)` (27 days before the activity, l.216–218) rather than 28; `TrainingRatingPage` uses a 0.05 %
  threshold for "precies op plan" (l.569) and a 1 s threshold for "geen verschil" (l.712); and
  `ActivityRepositoryImpl.findAll(after)` loads the full table and filters in memory (l.148–155) despite modest
  current data size. Recognised as small/edge observations; not recommended as separate improvements without a
  broader product decision or a demonstrated performance bottleneck (prompt §4).
- **`parseStravaDate` null `start_date` fallback and Strava refresh-token rotation:** not observed in real data and
  not relied upon for any claim; no item raised.
- **Browser-only and unverified observations:** no browser-driven finding (Garmin overlay text/polling, Garmin
  loading state, responsive layout, dark/light theme, final rendered CSS) is claimed as verified in this audit.

## 7. Final assessment

The application has no P0 issue: no evidence of corrupted stored data, changed measurement provenance or loss of the
Daily Advisor's sole authority was found. The most significant verified opportunity is **AUD-05**, because it
protects the meaning of a "confirmed" explanation and aligns `/deviations` with the existing GAP-EF acknowledgement
and elevation-quality rules. **AUD-06** and **AUD-07** are high-value, low-risk correctness fixes for the AI prompt
and weekly/dashboard data consistency, and **AUD-08** removes both wrong-value parsing and a server-error input.
**AUD-09** is a worthwhile reliability fix following the existing Garmin single-flight pattern. **AUD-10** and
**AUD-11** are small wording/label corrections; AUD-10 should start with the owner's intent and the safe wording
option. All proposals preserve tenant isolation, measured-data provenance, the deliberate GAP-EF limitation and the
Daily Advisor as sole daily-decision authority.
