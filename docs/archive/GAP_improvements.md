# Shared safety requirements for terrain-aware improvements

> **Archived 2026-12-22.** Historical record: the elevation gate, settings switch and terrain-aware implementations are
> built behind the default-off switch. Validation against an independent elevation source is a deliberate limitation in
> [`improvement-plan.md`](../improvement-plan.md). Read this file only for the original requirements and acceptance
> criteria.

> **Implementation priority:** Implement and test the shared reliability gate and settings control before enabling either improvement. The two improvements below remain required, but must not bypass these safeguards. Inspect the existing code and persistence model first; reuse existing elevation checks and GAP calculations rather than duplicating them.
>
> **Status 18 december 2026 (audit [`improvement-plan2.md`](archive/improvement-plan2.md) §2.1):** the gate and settings control are built, the default documented here and in `archive/improvement-plan.md` is OFF, and GAP-EF is still unvalidated against an independent elevation source. Turning the switch on now requires an explicit acknowledgement that GAP-EF is unvalidated; it is stored per gate version (`terrain_aware_performance_unvalidated_ack` = `elevation-v2`). A legacy `terrain_aware_performance = true` row without that acknowledgement is ignored and shown as off (it stays in the table until the user switches or confirms in the UI). Current pages fall back to ordinary EF, and no race receives a terrain-aware reading. Keep the switch off unless the user explicitly accepts the unvalidated method; validation against an independent source is still required before making it default.

## User-controlled feature flag

- Add `terrainAwarePerformanceEnabled` to the application's existing user settings, using the existing settings persistence and UI conventions. Default **false** for both new and existing users until historical validation passes; do not silently enable it during migration. Turning it on requires an explicit acknowledgement that GAP-EF is not validated against an independent elevation source; store that acknowledgement with the gate version so a legacy `true` row alone stays off.
- Expose a clearly labelled toggle, e.g. **Terrain-aware performance and race pacing**, with an explanation: "Uses elevation-adjusted analysis only when elevation data is reliable. Otherwise uses existing calculations." Show its current state.
- **OFF:** retain the current ordinary-EF performance comparisons, flat-course race pacing and existing split interpretations. Existing run-detail GAP displays may remain available as they are today. No new terrain correction may influence fitness verdicts or planned split targets.
- **ON:** permit terrain-aware comparisons and race pacing only through the common elevation-quality gate and the fallback rules below. The toggle is permission to *consider* GAP, not a command to trust every activity.
- Switching OFF must immediately restore the baseline results on the next calculation/view refresh, without deleting or changing imported activities, raw streams, ordinary EF, historical verdict inputs, or user preferences. Switching ON must recompute or invalidate cached derived results so stale values cannot survive a mode change.
- Persist the flag across app restarts. Include it in settings migration, serialization, caching keys/invalidation, UI state and tests as appropriate to the existing architecture. Do not create a second independent setting unless the architecture requires it; document any such decision.

## Shared elevation reliability gate

- Build one reusable, deterministic elevation assessment used by `EfIndex.trend`, `PeriodComparisonService`, `RunComparisonService`, race pacing and split analysis. Return a structured result with `quality` (`HIGH`, `MEDIUM`, `LOW`, `UNKNOWN`), eligibility for GAP-based *decisions*, reason codes and relevant diagnostics. Do not treat an arbitrary score as proof of accuracy.
- **Only HIGH** quality elevation may affect performance verdicts or terrain-aware split targets by default. MEDIUM may be shown as informational GAP with a caution, while LOW/UNKNOWN must fall back. Do not infer HIGH merely because an elevation stream exists, total ascent is large (e.g. 100 m+), or a watch has a barometer.
- Evaluate, where available: elevation stream completeness and alignment with distance/time; missing samples; non-finite values; implausible instantaneous changes and grades; spikes, oscillation and cumulative ascent inflation; GPS gaps; sampling resolution; sensor/source metadata; and smoothing sensitivity. Prefer existing project utilities and defensible, documented checks. Do not invent universal hard thresholds without calibrating them against representative historical data.
- Compare repeat runs on approximately the same route **only when** route matching, direction, distance and coverage are sufficiently similar. Compare aligned elevation profiles, not only total ascent. Example: runs on the same 10 km route reporting 8 m, 30 m, 9 m and 10 m should flag the 30 m recording for review, not automatically overwrite it or declare the others correct. A single historical route is not ground truth.
- Consider the *materiality* of correction: for nearly flat runs with negligible and/or uncertain GAP effect, prefer ordinary EF instead of adding noise. A legitimate long climb or descent can have a large GAP effect; size of correction alone must not mark it invalid.
- Preserve original elevation, pace, timestamps, EF and imports unchanged. Store quality assessment and GAP as derived/recomputable data with an algorithm version when persisted; invalidate/recalculate after relevant data, manual override, algorithm or setting changes.
- Provide a per-activity **Ignore elevation correction** override in the existing run UI, persisted across restarts. It must exclude that activity's GAP from decision-making while preserving ordinary EF and the original data. Allow removing the override. An override may downgrade eligibility but must not force unreliable data to HIGH. Make exclusion and its reason visible.
- When quality cannot be established from the available data, return UNKNOWN and use the baseline; never silently classify missing metadata as reliable. Avoid exceptions, NaN/Infinity, or fabricated elevation values.

## Comparison integrity and transparent UI

- Never mix raw ordinary-EF values and GAP-EF values as if they were directly comparable observations in one trend, statistical test or verdict. Do not count EF and GAP-EF from one activity as independent evidence.
- Select the metric **at the comparison/cohort level** using the same policy across all three comparison services: use GAP-EF only when all included observations are HIGH-quality and eligible, and the comparison meets existing sample/evidence requirements; otherwise run a coherent **ordinary-EF** comparison over the eligible baseline cohort. If that baseline is also not meaningful for strongly dissimilar terrain, retain existing uncertainty semantics and explicitly warn that terrain may confound the conclusion. Never silently discard low-quality runs merely to obtain a favorable GAP conclusion; report cohort/exclusion differences.
- The UI must distinguish `GAP-EF`, `ordinary EF`, and **mixed elevation availability** (a data-quality description, *not* permission to mix metric values in the test). Show the selected comparison metric, fallback reason, and number of runs eligible for each method. Do not claim a mixed-availability period was fully terrain-corrected.
- Preserve existing `EfVerdict`, evidence classifications, practical-significance thresholds, statistical tests and public APIs. Do not claim terrain correction improves accuracy without validation.

## Race-pacing safeguards

- For future race planning, prefer a sufficiently reliable *course* elevation profile with known distance alignment and provenance over noisy historical watch elevation. Validate coverage, split alignment and quality before computing targets. A historical run's elevation gain is not a substitute for the course profile.
- For completed races, assess recorded elevation independently. Only HIGH-quality profiles may drive terrain-aware split interpretation; otherwise show actual pace/time and use the existing flat-course interpretation with an explicit limitation.
- Compute grade from suitably smoothed distance-aligned elevation segments, not raw point-to-point spikes. Respect reasonable uphill/downhill behavior, cap implausible downhill pace recommendations, and avoid abrupt split-target changes caused by noise. GAP is an equivalent-effort estimate, **never** actual pace or elapsed time; technical trail difficulty is not captured by grade alone.
- Keep the existing predicted total race time as the target. Allocate adjusted split times so they sum to that total within existing rounding tolerance, including partial final splits; do not let an unreliable elevation profile alter total time.

## Mandatory rollout and acceptance criteria

1. **Baseline snapshot:** Run the existing implementation against the same historical database and save ordinary-EF trends/verdicts, eligible/excluded counts, race predictions, pacing plans and split analyses before changes.
2. **Shadow validation:** With the flag OFF, prove outputs match baseline. With it ON, run both paths side by side on flat road runs, hilly road runs and trails with trustworthy profiles; compare conclusions, eligible cohorts, correction sizes, fallback reasons, planned split totals and unexpected outliers. Manually inspect changed verdicts and suspicious routes, including repeat-route elevation disagreements.
3. **Safety tests:** Cover 8 m vs 30 m on the same route, 100 m+ genuine climbs, flat runs, missing streams, GPS gaps, noisy/spiky altitude, sustained climbs/descents, alternating grades, mixed-quality periods, manual exclusions, flag toggling/persistence, cache invalidation, migration defaults, and consistency across all three comparison services. Include property/invariant tests for finite outputs, no raw-data mutation, no mixed-metric verdicts and split-time sums.
4. **Gate:** Do not enable by default until historical validation supports the chosen thresholds and comparison policy. If the data cannot establish a trustworthy gate, ship the feature behind the OFF-by-default toggle with conservative fallbacks; document unresolved limitations rather than relaxing quality checks.
5. **Report:** Document thresholds and calibration rationale, source/quality signals available, files changed, historical comparison counts and verdict changes, exclusions/fallbacks, race pacing changes, test commands/results (`:core:test`, `:runner:test`) and remaining limitations. Update `archive/improvement-plan.md` sections 1.6 and 4 and its checklist only after successful implementation and validation. Do not commit/push unrelated changes.

---

# Implement improvement: GAP-corrected EF in all performance comparisons

Implement the remaining work from `archive/improvement-plan.md` §1.6.

## Objective

GAP-EF already exists in `GradeAdjusted`, `EfRun.efGap` and the run detail analysis. However, the following important comparisons still use ordinary EF:

- `EfIndex.trend` (Performance page and fitness tile).
- `PeriodComparisonService`.
- `RunComparisonService`.

Make these comparisons terrain-aware by using GAP-EF whenever reliable elevation data is available.

## Requirements

1. Inspect the complete existing implementations before changing anything.
2. Use the existing `GradeAdjusted` and `EfRun.efGap` calculations. Do not introduce a second GAP formula.
3. Use GAP-EF as the preferred metric when valid and sufficiently reliable.
4. Fall back to ordinary EF when GAP data is missing or unreliable.
5. Apply exactly the same selection and fallback rules in all three comparison services.
6. Keep the existing `EfVerdict`, evidence classifications, practical significance thresholds and statistical tests as the single source of truth.
7. Do not count ordinary EF and GAP-EF as independent evidence.
8. Clearly indicate in the UI whether a comparison uses GAP-EF, ordinary EF or a mixture because of missing data.
9. Explain when elevation correction is unavailable and avoid presenting a mixed comparison as fully terrain-corrected.
10. Preserve all existing functionality and API compatibility.

## Historical validation

Before making the new implementation the default:

- Run the old and new implementations against the same historical database.
- Compare the number of eligible runs and excluded runs.
- Compare ordinary EF and GAP-EF trends.
- Identify how many conclusions change between improved, worsened, stable and uncertain.
- Investigate whether any changed conclusions are caused by terrain correction or missing elevation data.
- Check whether the fallback produces sensible results.

Do not assume GAP-EF is automatically better merely because it corrects for elevation.

## Tests

Add tests for:

- Identical runs with different elevation profiles.
- Flat runs with valid elevation data.
- Missing elevation streams.
- Unreliable elevation data.
- Mixed periods where some runs have GAP-EF and others only ordinary EF.
- Consistency across all three comparison services.
- Preservation of existing evidence classifications.

Run `:core:test` and `:runner:test`.

## Documentation

Update `archive/improvement-plan.md` §1.6 and the checklist only after successful implementation and validation.

Report:
1. Files changed.
2. Calculation and fallback rules.
3. Number of historical comparisons affected.
4. Conclusions that changed.
5. Test results.
6. Any remaining limitations.

Implement the actual functionality. Do not stop after an audit or documentation update.



# Implement improvement: Elevation-aware race pacing and split analysis

Implement the remaining elevation-related race pacing improvement described in `archive/improvement-plan.md` §4.

## Objective

The current race pacing plan and split analysis assume a relatively flat course. GAP already exists in the application, but it is not sufficiently integrated into race pacing.

Make race pacing terrain-aware without replacing actual pace or elapsed-time measurements.

## 1. Inspect existing architecture

Inspect:

- `PacePlan`.
- `Pacing.halves`.
- Existing race prediction and pacing services.
- Split analysis.
- `GradeAdjusted` and its GAP calculations.
- Existing elevation streams and data-quality checks.
- Race course and elevation information available to the application.

Reuse existing domain calculations wherever possible.

## 2. Elevation-aware pacing

Develop a method to interpret planned and executed splits using elevation-adjusted effort.

Requirements:

- Account for elevation gain and loss per split.
- Distinguish uphill, downhill and relatively flat sections.
- Use GAP to compare equivalent effort across different terrain.
- Do not assume that the same actual pace is appropriate on every section.
- Preserve the total predicted race time and ensure split times add up correctly.
- Do not treat GAP pace as actual elapsed pace.
- Avoid excessive pace fluctuations caused by noisy elevation measurements.

## 3. Pacing recommendations

When reliable elevation data exists:

- Identify demanding uphill sections.
- Avoid unrealistic pace targets on climbs.
- Allow faster actual pace on suitable downhill sections without assuming unlimited speed.
- Distribute effort more appropriately over the course.
- Explain the effect of elevation on the proposed pacing.

When elevation data is unavailable or unreliable, retain the existing flat-course logic and explicitly state this limitation.

## 4. Historical validation

Compare the existing and new pacing analyses on historical races with different elevation profiles.

Include:

- Flat road races.
- Hilly road races.
- Trail races where reliable elevation data is available.

Check whether the new approach produces more sensible splits and whether it changes the interpretation of race execution.

Do not claim improved prediction accuracy without appropriate validation.

## 5. UI

Clearly distinguish:

- Actual pace.
- GAP pace.
- Elevation gain/loss.
- Planned pace.
- Actual split performance.

Use the same terminology and formatting throughout the race pages.

## 6. Tests

Test:

- Flat courses.
- Sustained climbs.
- Sustained descents.
- Alternating elevation profiles.
- Missing elevation data.
- Noisy elevation streams.
- Split boundaries.
- Total race-time consistency.

Run `:core:test` and `:runner:test`.

Update `archive/improvement-plan.md` §4 only after implementation and validation.

Report all changed files, formulas, validation results and limitations.