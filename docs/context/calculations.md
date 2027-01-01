# Calculations, rules and thresholds (single sources of truth)

All numbers and verdicts live in `core/` (pure Kotlin, unit-tested). Runner services call them; pages and builders only
format. When changing a formula or threshold, change the owning `core` object (and its test), bump the
`VERSION` constant when one exists (stored in snapshots/caches) and update this file. Never copy a threshold into
`runner/` or a template; add a helper to the owning `core` object instead.

## Version constants

| Constant | Value | Owner file (`core/src/main/kotlin/com/running/...`) | Purpose |
|---|---|---|---|
| `LoadAlgorithm.VERSION` | `load-v3` | `load/Load.kt` | TRIMP, hard sessions, rolling/EWMA, effects |
| `RecoveryAlgorithm.VERSION` | `recovery-v3` | `garmin/recovery/Baseline.kt` | Garmin recovery baselines/bands |
| `DailyAdvisor.VERSION` | `daily-advisor-v1` | `coach/DailyAdvice.kt` | Stored in every daily snapshot |
| `RaceAlgorithm.VERSION` | `race-v4` | `race/Race.kt` | Race prediction, anchors, ranges |
| `TerrainPacing.VERSION` | `terrain-pacing-v1` | `race/TerrainPacing.kt` | Elevation-based pace plan |
| `PerformanceAlgorithm.VERSION` | `performance-v4` | `strava/analysis/performance/Common.kt` | Per-run performance metrics/comparisons |
| `ElevationGate`/elevation | `elevation-v2` | `strava/analysis/performance/ElevationQuality.kt` | Elevation quality gate |
| `ElevationGain` | `elevation-gain-v1` | `strava/analysis/performance/ElevationQuality.kt` | Verified elevation gain for terrain class |
| `OsmTerrain` | `osm-v1` | `strava/analysis/terrain/OsmTerrain.kt` | OSM surface check/cache |
| `PatternAlgorithm.VERSION` | `patterns-v1` | `patterns/Patterns.kt` | Automatic patterns |
| `DeviationAlgorithm.VERSION` | `deviation-v1` | `explain/Deviations.kt` | Run deviation detection |

`CentralDefinitionsTest` (`core/src/test/kotlin/com/running/CentralDefinitionsTest.kt`) asserts that pages share the
same verdict: HRV band (Herstel vs Belasting), evenness, max HR source.

## Daily Advisor (`coach/DailyAdvice.kt`)

`DailyAdvisor.recommend(CoachInput): DailyAdvice` is **the only authority** for today's training decision. AI only
explains. `WeeklyPlanner` reuses the same helper functions (`gapAfterHard`, `gapAfterLong`, `qualityFits`, `longFits`,
`nextQuality`) so daily and weekly advice cannot disagree.

`AdviceKind`: `REST`, `RECOVERY`, `EASY`, `LONG`, `TEMPO`, `INTERVAL`, `RACE` (mirrors `PlannedKind`, maps to
`SessionClass`). Each has a fixed Dutch lead sentence. `isQuality` = tempo/interval/race; `isHard` = quality + long.
`AdviceKind.doneKind(done)` is the one mapping from the hardest run of a day to an `AdviceKind`.
`DailyAdvice.displayKind` uses that mapping when `rule == "training_al_gedaan"`: the advisor keeps `kind = REST` for
the rest of the day, while the week, `/today`, `/calendar` and the prompt show the measured training. `WeeklyPlanner`
counts a session completed today (measured km/minutes) as a training day, not as a rest or forecast day.
`AdviceAlternative` always offers a lighter option derived from the advice (very easy / easy / rest), with usual
minutes/km or `null` when unknown (never invented). `AdviceTone` OK/ATTENTION/URGENT/UNKNOWN; `AdviceConfidence`
NORMAL/CAUTION/INSUFFICIENT; `ReasonTone` KEY/SUPPORT/CAUTION/INFO.

Constants (`DailyAdvisor`): `PAIN_ALERT_SEVERITY=7`, `PAIN_NOTE_SEVERITY=4`, `SLEEP_SHORTFALL_MINUTES=60.0`,
`MANY_SIGNALS=3`, `SOME_SIGNALS=2`, `RETURN_RECOVERY_DAYS=14`, `SHORT_BREAK_DAYS=7`, `RETURN_BUILDUP_RUNS=3`,
`RETURN_BUILDUP_RUNS_LONG=4`, `RACE_WEEK_DAYS=7`, `FREE_LONG_DAYS=6`, `MIN_DAYS_AFTER_HARD=2`,
`MAX_QUALITY_LAST_7=2`, `MIN_DAYS_AFTER_LONG=5`, `MIN_DAYS_QUALITY_AFTER_LONG=2`.

Rules encoded there (verify in source before changing): race/goal/planned race takes priority within the race week;
pain signal outranks the plan; short break (<7 days) gives easy return runs (3 or 4 after a long break >14 days);
return build-up before intensity; minimum gap after hard/long (or owner's own `requiredAfter*` from
`PlanService`/recovery); max 2 quality sessions in last 7 days; no third quality, no quality within 2 days after a
long run; condition `RStance.AGAINST` blocks quality; sleep shortfall, fatigue signals and readiness levels shift
toward rest/easy; missing Garmin data degrades to load/plan/pain only (confidence CAUTION/INSUFFICIENT, never
invented).

`PainSignal` (`coach/PainSignal.kt`): window 14 days, `ALERT_SEVERITY=7`, `NOTE_SEVERITY=4`;
`PainEntry.worthChecking` = pain at rest/walking, or bone/tendon spot (`SHIN`, `HEEL`, `FOOT`, `ACHILLES`) with
severity ≥4. Never diagnoses, never declares a run safe.

`DailySnapshot` (`coach/DailySnapshot.kt`): immutable record with provenance per fact
(`SnapshotProvenance`: measured/calculated/estimated/unknown), versions, planned and done training. Stored by
`DailySnapshotService` via `DailyAdviceSnapshotRepository`. `SnapshotLoad` stores the chronic window sum in `chronic`
and, additively since AUD-23, the weekly average in nullable `chronicPerWeek`; legacy snapshots without it show the
stored sum under the label "Som van je belasting over N dagen" (never as an average week). Model/advice changes that
affect stored snapshots should consider the version fields.
`CoachInput.relativeDay` (default `"vandaag"`) is the relative-day wording in plan and week reasons; `WeeklyPlanner`
passes `"deze dag"` for days after today so future days never say "vandaag".

`Plan` (`plan/Plan.kt`): `PlannedKind` (EASY/LONG/TEMPO/INTERVAL/RECOVERY/RACE/OTHER/REST; `supportsStructure` for
INTERVAL/TEMPO/LONG, `stepsArePaceTarget` for INTERVAL/TEMPO only), `PlannedForm` (interval, tempo and long-run forms
such as `LONG_PROGRESSIVE`/`LONG_BLOCKS`), `PlannedStep` (reps × meters, pace bounds, recovery), `PlannedSession`;
`PlanMath` (estimate load from the owner's own `EstimateRate` per session class, usual build-up), `PlanDescription`
(Dutch text), `PlanTargetPace`, `PlanStatus` (NO_PLAN/PLANNED/DONE/DIFFERENT/MISSED/REST_DONE/REST_BROKEN/EXTRA;
"other training" is not failure), `PlanWeekReport`. Long-run steps are descriptive blocks (e.g. easy + marathon-pace
block + easy): they show in the plan/advice text and `plannedDistanceKm`, never set the whole-session pace band
(`paceFast`/`paceSlow`) and are never compared rep-by-rep in `TrainingAssessment`. `PlanCalendar`
(`plan/PlanCalendar.kt`) builds the month view incl. advice.

## Load and response (`load/`)

- `Load.kt` (`LoadAlgorithm.VERSION=load-v3`): `Trimp` internal load with Banister coefficient `trimpB=1.92`
  (`LoadConfig`), fixed `HrReference(maxHr, restHr)` for the whole history, `TrimpSource`
  STREAM/AVERAGE/NONE, minimum HR coverage 0.80; `SessionClass` and `SessionType.toSessionClass()`; `HardSession`
  (hard-percentile 0.90 over 180 days, `minHardShare=0.20` when zone data exists, so a calm long run is not hard).
  `DailyLoad`, `HardSessions`, `Rolling` (acute 7 / chronic 28), `Ewma`, `OwnBand` (owner's own 26-week band),
  `Weekly` (week load and ACWR-like ratios), `Progression`. `LoadWindows` defaults: acute 7, chronic 28, chart 180,
  bandWeeks 26, followUpMornings 3, isolationDays 2, recoveryHorizon 5, deloadPct 70, detrainingDays 14,
  efSignalDays 14, normDays 28, componentsDays 28. `LoadConfig` minimum counts (`minWeeksBefore=4`,
  `minIsolated=8`, `minRecoveryEquivalence=15`, `minRestDays=15`, etc.) and model settings (`modelMinDays=180`,
  `resamples=2000`, `seed=42`).
- `Signals.kt`: `FatigueSignals` (`SignalKey`, counts tell how many signals are out), `SessionReadiness`
  (`ReadinessType` EASY/LONG/TEMPO/INTERVAL/RACE; `ReadinessLevel`; `Stance`), `DailyDeviation` (strong HRV/Fatigue
  flag used by the advisor and pages).
- `Response.kt`: `ResponseAnalyzer` (morning metrics response after sessions), `RestDays` (HRV/resting HR effect of
  rest days), `LongRunDuration` (duration effect of long runs), `ResponseStats`, `MorningDeviation`.
- `Model.kt`: `FitnessFatigue` (Banister/CTL-ATL style fit on TRIMP, configurable min days/points, walk-forward
  validation, gain ≥10%, stability ≥0.80), `RecoveryForecast` (forecast per day + check).
- `Effects.kt`: `Deload`, `FatigueAdjusted`/`RelativeEf`, `BlockEffect`, `Frequency`, `Detraining`, `AdaptationLag`.
- `Components.kt`: four load components (cardiovascular, mechanical, intensity, duration) over 28 days.
- `Blocks.kt`: `BlockCompare` for `/blocks` (two blocks of N weeks ending at race/yesterday).
- `MorningAfter.kt`: `MorningAfterAnalysis` (verdict per morning metric).
- `Statistics.kt`: `LoadStats` (stats helpers, shared testable math).

## Garmin recovery and physiology

- `garmin/recovery/Baseline.kt` (`recovery-v3`): windows `7, 28, 60, 90`, `PRIMARY_WINDOW=28`; baseline is the
  **median** of the N days before the day, minimum count `ceil(70%)` (`minimumCount`), spread = robust SD
  `max(1.4826 * MAD, 1.0)` (`SD_FLOOR=1.0`). Bands: `DEVIATING_AT=1.5`, `STRONG_AT=2.5` robust SD.
  `NormSide`: `BOTH_SIDES`, `HIGHER_ONLY` (resting HR: only higher is a warning), `LOWER_ONLY` (sleep duration and
  Body Battery at waking: only lower is a warning). `MetricAnalyzer`, `Trend` (recent vs previous baseline),
  `SustainedDirection`; `GarminHrvNorm` (Garmin's balanced range check), `GarminRangeNorm`.
- `garmin/recovery/HrvClassifier.kt`: **one HRV classification everywhere** — Garmin's balanced range first
  (`HrvBasis.GARMIN_RANGE`), else the own median norm (`OWN_NORM`). Sustained: ≥5 of last 7 days on same side, at
  least `DEVIATING_AT` steps out.
- `garmin/recovery/SleepPhaseAnalysis.kt`: local transparent sleep-night analysis for the button in the sleep card
  (`/recovery`, day view). Components and weights: duration 30 %, deep 20 %, REM 20 %, light 10 %, awake in bed 10 %,
  regularity 10 %. Duration: 10 from the owner's sleep target, -1/15 min below. Deep/REM: 10 from the indicative lower
  bound (15 % / 20 %), -1 per percentage point below; light: 10 in 45–55 %, -0.5 per point outside; awake: 10 up to
  5 %, -0.8 per point above; regularity: 10 at an average start/end SD ≤30 min, -0.2 per minute above. Own-norm
  correction: ≥1.5 robust SD on the unfavourable side of the 28-day median costs 0.5 point, ≥2.5 SD costs 1 point.
  Missing components are dropped and weights redistributed; hidden stages (>10 % unmeasurable) are not scored. The
  score is indicative, not clinically validated (Garmin estimates).
- `garmin/recovery/Recovery.kt`: readiness components (HRV, resting HR, sleep, Body Battery, ...), formulas in
  `Analyses.kt` (HRV analysis, resting HR, `SleepAnalysis` debt/regularity/quality/target, Body Battery, stress).
  `DailyNorms` (`Daily.kt`), `ReadinessHistory` (`History.kt`, base rate for honest interpretation),
  `PeriodAnalysis` (`Period.kt`).
- `physiology/Physiology.kt` and `PhysiologyZones.kt`: **precedence manual > measured (Garmin) > estimate** for
  max HR, resting HR, LTHR and critical speed. Parameter ranges: max HR 120–230 bpm, resting HR 30–120 bpm,
  LTHR 100–220 bpm, critical speed pace 2:00–15:00/km; resting baseline needs 14 Garmin days. Every page asks
  `Physiology`/`PhysiologyZones` (`hrSet`, `hr`, `pace`), never picks its own source. `HrZones.resolveMaxHr`
  (`strava/analysis/Models.kt`): Garmin setting first, else p95 estimate (`MaxHrSource`, spike-proof ≥20 runs).
  Zone methods (`ZoneMethod`): Garmin zones, app `%max`, Karvonen (`Zones.kt` `HrZoneSet`/`ZoneSource`,
  `ZoneDistribution`).

## Race (`race/`)

- `Race.kt` (`race-v4`): `RaceConfig` defaults — min own-error races 5, min taper races 6, min group races 4, min
  pacing races 3, min feasibility weeks 26, calm start 2%, specificity 20 min, longest-run share 0.75, recent anchor
  days 60, pace tolerance 3%, goal match tolerance 10%, trim 10% each side, recency e-fold 42 days, personal
  exponent needs walk-forward gain ≥2% with ≥6 model races / ≥5 personal races / span ≥1.8×, exponent profile 365
  days, pair time constant 120 days, shrink 2 pseudo-pairs toward 1.06, own-error range band ratio 1.5, min band
  errors 3, widen 1% per distance doubling, log max age 14 days, progress min 5 points / 14 days / 6 weeks,
  resamples 2000, seed 42. `RaceWindows` (anchor/taper/pacing/chart periods) are adjustable on the page.
  `Races`, `Anchors`, `Prediction` (single-anchor Riegel predictions, median); `RacePredictor` in
  `strava/analysis/Models.kt` (Riegel exponent 1.06, ratio 0.4–2.5, min 2 anchors, valid 210 s–230 min).
  `RacePrediction.seconds` equals the unrounded point estimate (`rawSeconds`); prediction times and ranges are
  never rounded for display. The race page, plan line, preparation evolution and dashboard tile all show the
  unrounded value.
- `Model.kt`: `RaceModelFitter` (race-v4) chooses plain/recency weighting and standard/personal exponent by
  **walk-forward** comparison only; `RaceModel` label/explanation. Never in-sample fitting.
- `Plan.kt`: `Pacing`, `PacePlan`, `GoalFeasibility`, `GoalBand`, `Specificity`; `Readiness.kt`: `RaceReadiness`,
  `RaceWeek`; `History.kt`: `Taper`, `PostRaceAnalysis`, `Retrospective`; `Accuracy.kt`: predicted vs actual;
  `RaceProgress.kt`: goal evolution (frozen points, minimum span); `Candidates.kt` (possible races from Strava);
  `PredictionLog.kt` (logged predictions vs outcome, max age 14 days).
- `TerrainPacing.kt` (`terrain-pacing-v1`): pace plan from an elevation profile. Limits: uphill slowdown factor
  ≤1.35, downhill speedup ≤1.15, grade clamp ±12%, consecutive factor change ≤1.20, smooth half-window 100 m,
  grid 25 m, min profile coverage 95%, max overshoot 25%. Needs a HIGH-quality elevation assessment (or manual
  ignore); rejects low/medium/unknown profiles. Splits sum to target for every distance.

## Performance (`strava/analysis/performance/`)

- `Common.kt`: `PerformanceAlgorithm.VERSION=performance-v4` (v4: comparisons use only the external weather temperature; the Strava sensor temperature is single-run display only); `PerformanceConfig` defaults (warm-up 10 min,
  min steady 30 min, speed CV ≤0.10, elevation ≤15 m/km, HR coverage 0.90, min runs trend/drift 5, durability
  ≥75 min, min interval sessions 3, min HRR 10, min power runs 5 / coverage 0.70, consistency 8 weeks, max temp
  gap 8 °C, `durabilityLateBaseline=true` for minute 20–30). `Stats`, `DifferenceTrend`.
- `CleanRun.kt`: cleaning streams for analysis (warm-up removal, pauses, invalid samples); `Series`.
- `Comparable.kt`: `ComparableRuns` — one comparability filter (`RunProfile`, `Criterion`, `Agreement`,
  `ExclusionReason`, distance/temp/HR/speed margins) and `Consistency`.
- `RunComparison.kt`: pairwise run comparison (steady metrics, intervals, intervals overview; `RunCurves`).
- `EfIndex.kt`: efficiency factor per run and trends/strata; `EfVerdict` in `Models.kt`
  (`THRESHOLD_PCT=3.0`, min 5 easy runs / 3 interval sessions).
- `SteadyAndDrift.kt`: `GradeAdjusted` (GAP), `TerrainClass` (flat below 5, rolling 5–15, hilly above 15 m/km,
  from `ElevationGain.verify` when a stream is passed), `SteadyRun` (steady-window detection + failure reasons),
  `DriftAnalysis` (decoupling).
- `Durability.kt`: `DurabilityProfile`, `LongRun`.
- `Intervals.kt`: `HeartRateRecovery` (60 s drop, last 30 s average since performance-v3), `IntervalPerformance`
  (rep speed/HR vs comparable).
- `Power.kt`: `PowerEfficiency` (running power, Strava), `CriticalSpeed` (CS fit).
- `RepComparison.kt`: rep-to-rep comparison.
- `Zones.kt`: `HrZoneSet`, `ZoneSource`, `ZoneRun`, `PeriodZones`, `SessionMix`, `ZoneDistribution`.
- `ElevationQuality.kt` (`elevation-v2`): `ElevationGate` assesses altitude stream quality (HIGH/MEDIUM/LOW/UNKNOWN),
  reasons and manual ignore; terrain pacing and hilly comparisons depend on it.
- `ElevationGain` (`elevation-gain-v1`): verified elevation gain for terrain class and comparability. Keeps Strava's
  `total_elevation_gain` unless `ElevationGate` flags recording noise (`NOISE_REASONS`: altitude_spike,
  altitude_jump, altitude_oscillation, noisy_elevation, smoothing_sensitive); then uses the lower of the summary and
  the stream ascent after a 10 s moving average + 5 m hysteresis filter (`NOISE_GAIN_STEP_M`). Without an altitude
  stream or with too few samples the summary stands. Performance (`PerformanceAlgorithm.VERSION=performance-v4`),
  `TrainingAssessment`, `/activity` and `/rate-training` pass the stream so watch jitter cannot make a flat run
  "glooiend" or drop it from comparable runs.
- `TerrainComparison.kt`: terrain-aware metric comparisons.
- `Behind these`: `IntervalAnalysis.kt` (rep detection), `LapClassifier.kt` (`strava/domain`), `WorkoutStructure.kt`
  (blocks/steps from laps), `TrainingAssessment.kt` (per-run judgement: thresholds documented inline:
  pace fade 3/6%, decoupling 5/10%, recovery lap ratio 1.10/1.03, short rep <60 s, halves band 5%, min 3 reps,
  tempo ≥8 min, steady ≥20 min with 10 min warm-up, very short <15 min, plan match: pace 3 s/1.5%, attention
  10 s/4%, easy 10 s/3% and 20 s/6%, HR diff 5 bpm, rep match 15%, pace intensity 2%). `RatingTone`
  GOOD/ATTENTION/BAD/UNKNOWN, no numeric score.
- `Evenness.kt`: ONE definition of "gelijkmatig": spread `(slowest−fastest)/mean × 100` over segments,
  `GOOD_PCT=8`, `ATTENTION_PCT=15`, min 3 segments; `tone(...)`. Reps use CV in `IntervalAnalysis`, never called
  evenness.
- `Models.kt`: `EfficiencyFactor`, `EfVerdict`, `RacePredictor`, `HrZones`.
- `Units.kt`: `isRun`, `Format` (Dutch number/date/pace formatting and `Format.plural(count, singular, plural)` for
  Dutch counts; use it, not ad-hoc formatting or `(en)`/`(s)` notation), `WorkoutType`,
  `Cadence` (Strava per-foot ×2 = spm), `ActivityTime`.
- Activity page: "Snelste kilometer" is `BestEffortFinder.fastest(time, distance, 1000.0)` (rolling exact 1 km,
  elapsed time so pauses count, GPS-jump and plausible-speed filter); unavailable when there is no reliable stream or
  the activity is shorter than 1 km. Strava `max_speed` is shown only as "GPS-pieksnelheid (indicatief)".
- `TrainingAssessment.kt` + `strava/analysis/Evenness.kt` shared by `/activity` rating and `/compare`.

## Terrain (`strava/analysis/terrain/`)

`Terrain.kt`: `Terrain` ROAD / TRAIL / MIXED / UNKNOWN (never silently ROAD; UNKNOWN is its own cohort);
`Technicality` NON_TECHNICAL / TECHNICAL kept separate from surface; `TerrainClassifier` (manual > Strava
`TrailRun` > reliable OSM > stored default for new activities > UNKNOWN; `TerrainSource.DEFAULT` is a stored
standard choice, not a measurement); `TerrainGap`. `OsmTerrain.kt` (`osm-v1`): reliability-gated GPS-route-vs-OSM
surface check (`OsmSurface` from `surface`/`tracktype`, link radius 25 m, min 8 samples, route/surface coverage
≥0.80, unpaved share ≥0.75 trail / ≤0.25 road, HIGH confidence at coverage ≥0.95); missing data yields UNKNOWN,
never a guess. Settings/override stored via app settings; every surface decision can be corrected on `/terrain`.
`TerrainSettings` (`default_terrain_for_new_activities`, absent = ROAD + NON_TECHNICAL) is stamped only on
newly inserted runs without another source (`ActivityRepositoryImpl`); existing rows are never rewritten and
Strava `TrailRun` is never pre-set. The stored default is persisted as `terrain` + `technicality` +
`terrain_source = NONE` (existing DB check constraints do not accept a new source enum value); the classifier
reports it as `TerrainSource.DEFAULT`. `TerrainService` in runner contains the Strava+OSM assembly; pure
classification stays in core.

## Weather and wind (`weather/Weather.kt`, `weather/Wind.kt`, `weather/RepWind.kt`, `weather/WeatherText.kt`)

Weather comes from an external model (Open-Meteo) as a **single hourly value at the activity's start coordinates and
start hour**, stored per activity (`Activity.weather`); it is never a measurement at the runner and not weather per
point of the route. `WeatherText` is the one Dutch wording (Strava-style summary, source note, wind sentence, limits)
used by `/activity`, `/performance/run`, deviations and the AI prompt; the UI labels it "extern weermodel".
`WeatherCondition.fromWmo` maps WMO codes; unknown/missing fields are omitted, never zero.
- Location/time resolution: only one request point/time per activity (avoiding per-segment weather calls); the
  nearest-hour fallback in backfill accepts at most 90 min. Backfill groups missing activities by 0.01° bucket and
  calendar month, skips treadmills/locations already filled, and logs/continues on a failed bucket. Runs longer than
  `Wind.SINGLE_HOUR_AFTER_SECONDS=90 min` get the `START_HOUR_ONLY` limitation; a full per-route weather model is
  deliberately not fetched because it would multiply API calls for an app estimate with unvalidated coefficients.
- Research vs model assumptions vs app estimate: research on running aerodynamics (Pugh 1970/1971; Davies 1980) shows
  drag grows roughly with relative air speed squared and that headwind costs extra oxygen/pace while tailwind only
  partly helps. The app **assumes** a steady hourly wind at the start point, linear coefficients independent of
  running speed/air density/body size, no crosswind drag and no gust term. The resulting pace correction is an APP
  PROPOSAL (class D, not validated); no better validated model with the available inputs justified new coefficients,
  so the formula is unchanged and its limits are documented and surfaced instead.
- Nominals: `Wind.headwindKmh` = speed × cos(wind-from − run-bearing), positive = headwind; crosswind component =
  speed × sin(...), reported as distance-weighted absolute `WindEffect.crosswindKmh` but **not** in the pace formula.
- Pace correction: `HEADWIND_SECONDS_PER_KM_PER_MS=3.0` per m/s headwind, `TAILWIND_SECONDS_PER_KM_PER_MS=1.5`
  per m/s tailwind (half the benefit), linear.
- Route effect: distance-weighted average per GPS segment (`routeSegments`: segments 0.5–500 m; stationary points
  ignored, jumps >500 m counted as rejected). `WindEffect.kind` names headwind/tailwind from
  `NAMED_EFFECT_SECONDS_PER_KM=6.0`; `CROSSWIND` only when `crosswindKmh ≥ CROSSWIND_MIN_KMH=8` and
  `≥ CROSSWIND_SHARE=0.5` of wind speed; calm (`windSpeedKmh < CALM_WIND_KMH=1`) and negligible effects
  (`NEGLIGIBLE`, including light wind below the naming threshold) are separate kinds, never labelled crosswind.
  `NOTABLE_SPEED_KMH=15.0` is the threshold to mention wind as a possible explanation for rep spread;
  `adjustedPaceSecondsPerKm`/`adjustedSpeedMs` remove the estimated effect (`PerformanceService` exposes `weather`
  and `windEffect` per run). The wording prints the averaged headwind/tailwind component only when it agrees with
  the label (at least 1 km/u after rounding); a route with zero or opposite average component (out-and-back) gets
  the mixed-wind wording instead of a contradictory component. A GPS stream with points but no usable segment
  returns no effect instead of falling back. Only when there is no GPS route does a straight start→end line apply
  (displacement ≥ `MIN_DISPLACEMENT_M=200`), and that fallback is `WindBasis.START_TO_END_LINE`,
  `WindConfidence.LOW` and `WindLimit.START_TO_END_FALLBACK` with an explicit loop/out-and-back warning.
- Confidence (`WindConfidence.GOOD/LIMITED/LOW`, `WindLimit` reasons): GPS quality (`<5` segments or `<150 m` → LOW;
  `<20` segments or `<500 m`, or large jumps → LIMITED), gusts (`≥1.5×` mean or `≥15 km/h` above mean → LIMITED),
  notable crosswind (`≥8 km/h` and `≥50 %` of wind speed → LIMITED) and long runs on one hourly value → LIMITED.
  `WeatherText.windLimitsNote` turns these into Dutch text; `repWindCell` marks LOW `(onzeker)` and LIMITED `(beperkt)`.
  Missing wind speed/direction or missing usable route still yields no wind effect, shown as unavailable.
- Per-rep wind (`RepWind.kt`): for interval sessions `IntervalPerformance.analyze` applies the same `Wind.routeEffect`
  to the GPS points inside each rep's lap (`lap.startIndex..endIndex`), giving `Rep.windEffect`, `Session.repWind`
  (`RepWindStats`: headwind/tailwind/neutral rep counts, mean penalty/benefit, spread, consecutive groups, low/limited
  confidence counts) and the Dutch `WeatherText.repWindSummary`/`repWindCell`. This keeps tailwind in the first reps
  and headwind in the last reps visible even when the whole-route average is neutral. Each rep uses **only its own
  GPS slice**; the session/whole-run average correction is never applied to a rep. The measured pace stays untouched;
  `/performance/run` shows actual pace and (only when the user ticks "Wind per rep tonen in de tabel" in the intervals
  section, query `wind=true`, default off) a separate wind-adjusted pace column per rep (`RepRow.windAdjustedPace`).
  With the box off only the interval table hides per-rep wind, wind notes and wind columns; the "Weer en wind" metric
  stays visible.
  Per-rep naming uses the same `WindEffect.kind` threshold as the run summary (headwind/tailwind only from
  `NAMED_EFFECT_SECONDS_PER_KM`; crosswind, calm and negligible count as neutral). Per-rep wind is only computed
  when `stream.latlng` is index-aligned with `stream.time` (same length and non-empty time), because the parser
  drops missing GPS points and lap `startIndex`/`endIndex` index the time stream; otherwise the reps stay
  unmeasured. Missing GPS per rep leaves that rep unmeasured.
- Downstream: EF, GAP, HR drift, TRIMP, training load, recovery and daily advice never use the wind effect; wind is
  only an explanation candidate in deviations/AI (AI prompt says possible explanation, never proven cause; wind-adjusted
  pace separate). A LOW-confidence route estimate is listed under `UNDETERMINED`, not `POSSIBLE`, in deviations.
- Wind height: Open-Meteo wind is the model's **10 m wind** (`wind_speed_10m`, `wind_direction_10m`,
  `wind_gusts_10m`) and is **not adjusted** to the runner's height (roughly 1.5 m). Wind is generally weaker near the
  ground, so using the 10 m value unchanged likely **overstates** the estimated effect at the runner (especially on
  open routes); the wind at the runner can differ. Temperature is the 2 m air temperature.
- Run temperature: **all comparisons between runs** (`ComparableRuns`, `RunComparison`, deviations, patterns, EF
  trend temp cap) use only the stored external Open-Meteo weather temperature (`RunAnalysis.tempC`); when weather is
  missing, temperature is unknown (no fallback to the watch); the deviation explanation says the comparison
  temperature from the weather model is missing and that an optional watch measurement does not count. The Strava
  temperature stream stays as
  `RunAnalysis.sensorTempC` for single-run display only, labelled "meting" (Strava-temperatuurstroom, horloge), never
  used in comparisons. `PerformanceAlgorithm.VERSION=performance-v4` refreshes cached per-run analyses.

## Patterns (`patterns/Patterns.kt`, `patterns-v1`)

`PatternDetector.detect(...)`: six patterns with `PatternKey` — `EFFICIENCY` ("Sneller bij dezelfde hartslag"),
`HR_AT_SPEED`, `INTERVAL_RECOVERY`, `LONG_RUN`, `VOLUME_WITHOUT_GAIN`, `AFTER_REST`. `PatternConfig` defaults:
window 90 days, min 5 per side, min 3 recovery sessions, min 5 long runs, min 4 rest runs, meaningful EF 3%,
HR 2 bpm, HRR 1 bpm, long-run EF 2%, volume 10%, rest history 180 days, rest ≥2 full days, comparability limits
(distance ratio from `ComparableRuns`, temp 5 °C, HR gap 5 bpm, speed gap 3%, HRR drop >0). Uses `Conclusions`
(Welch/t-test, equivalence, Hedges' g, Holm correction across patterns, `Evidence` classes); `Comparability`
COMPARABLE/LIMITED/NOT_COMPARABLE/INSUFFICIENT. Insufficient data → no claim.

## Deviations (`explain/Deviations.kt`, `deviation-v1`; `explain/RecoveryLoad.kt`)

`DeviationDetector.explain(...)`: detects runs that deviated from the owner's usual for that kind of session and
classifies causes as `ExplanationClass` established / possible / cannot determine, with `Factor`
(load, recovery/sleep/HRV, temperature, wind, elevation, surface, lifecycle, pacing, etc.), `SurfaceClass`,
`DeviationUnit`. `ExplainConfig` defaults: baseline 180 d, window 90 d, min comparables 5 (interval 3), meaningful
EF 3%, HR 2 bpm, pace 3%, interval CV 2%, max HR gap 5 bpm, speed gap 3%, temp diff 5 °C, elevation diff 5 m/km,
usual load excess 15%, hard lookback 2 days, recovery mornings 3, load lookback 3 d, acute load window 36 h vs
usual 72 h, min load history 10, duration percentile 0.90, min acute load 600 s. `AcuteLoadAssessor` in
`RecoveryLoad.kt` compares load in the 36 h before a run with the owner's usual 72 h; reports effect
(`RecoveryLoadEffect`) and baseline. The page (`/deviations`, `/activity/{id}` `/why`) shows causes, possible
explanations and what the app cannot determine. Wind can be a `POSSIBLE` factor when the estimated route pace effect
is at least `Wind.NAMED_EFFECT_SECONDS_PER_KM` **and** the route confidence is not `WindConfidence.LOW`, with the
wind-corrected pace in the sentence; for interval spread the per-rep wind note (`DeviationInterval.repWindNote`) is used
when available, otherwise notable wind speed (`Wind.NOTABLE_SPEED_KMH`) may name wind as a possible factor. A strong
but low-confidence route estimate and missing wind data are listed under `UNDETERMINED`, never silently ignored.

## Evidence and statistics (`evidence/Evidence.kt`, `EvidenceText.kt`)

`Evidence` classes: STRONG, INDICATION, NO_DIFFERENCE, BELOW_THRESHOLD, INSUFFICIENT (with `Conclusion` carrying
direction, effect, p, equivalence, n, means, reason). `Conclusions`: `ALPHA=0.05`, `MIN_EFFECT_G=0.2`,
`STRONG_MIN_PER_SIDE=5`; classification order in `classify`: significant+relevant+enough obs+effect ≥0.2 → STRONG;
relevant → INDICATION; equivalence confirms band → NO_DIFFERENCE (affirmative); significant but below practical
threshold → BELOW_THRESHOLD ("measured but too small"); else NO_DIFFERENCE ("data show no difference", never proof
of equality). `afterHolm` can only weaken (Holm family-wise correction). `compare(...)` relative and absolute
variants, `EvidenceStats` (Welch, Hedges' g, TOST equivalence, t-test), `Conclusions.effect...`.
`EvidenceText` maps classes to Dutch labels/tones. Never invent a statistical claim outside these helpers.

## Pain journal (`pain/Pain.kt`, `pain/PainAnalysis.kt`)

`PainEntry` (severity 0–10, spot, trend, when, note) in `PainRepository` port. `PainAnalysis` summarizes entries
trends/spot; `PainLoad` ties logs to load/recovery windows (7 days before). `PainSignal` is the only consumer used by
the Daily Advisor. The journal never diagnoses; `worthChecking` only triggers a caution line.

## Formatting and dates

- Dutch number/date formatting: `Format` (`strava/analysis/Units.kt`) and `PerfDates` (`runner/.../analysis`).
  Thymeleaf locale is fixed `en` on purpose; do not rely on template locale for decimal separators.
- Dutch labels for enums live next to the enum (`label`), not in templates. Keep wording aligned with
  `docs/ui-guidelines.md` (plain Dutch, one name per thing, explain hard terms).

## Where a new rule belongs

1. Put pure logic + thresholds in the owning `core` object with a `data class ...Config`/`Windows` default object.
2. Add unit tests in `core/src/test/kotlin/com/running/...` (golden values / boundary tests).
3. Expose through the existing service or a new `AnalysisService`; do not add Spring to `core`.
4. Cache derived reports per tenant/day/data revision like the other services (`DataRevision`), including any
   version constant in the cache key when behavior changes.
5. Update this file and `architecture.md`/`pages-and-frontend.md` if routes or wiring change.
