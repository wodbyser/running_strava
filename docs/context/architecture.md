# Architecture and wiring

## Modules

| Module | Role |
|---|---|
| `core/` | Pure Kotlin/Java library (no Spring, only Jackson annotations). Domain models, algorithms, rules, use cases, SPI ports. All pure logic is unit-testable here. |
| `runner/` | Spring Boot 3.4 app (Java 23, Kotlin 2.1.20). REST/HTTP clients, JPA adapters, services, page builders, Thymeleaf controllers/templates, schedulers, security, multi-user. Implements the SPI ports from `core`. |
| `buildSrc/` | Convention plugins (`kotlin-module`, `spring-boot-module`): Java 23 target, `.env` loading, default profile. Do not change the JVM target; run Gradle with JDK 23. |
| `deploy/` | Docker/Postgres/Tailscale deployment scripts and runbooks (Windows PowerShell + Linux shell). |

## Core packages (`core/src/main/kotlin/com/running`)

| Package | Responsibility | Main entry points |
|---|---|---|
| `.strava.domain` | Strava domain models, lap/workout classification | `Activity`, `Lap`, `ActivityStream`, `LapClassifier`, `WorkoutStructure`, `PersonalBaseline`, `StravaToken`, `SyncStatus` |
| `.strava.analysis` | Shared formatting, aggregates, best efforts, intervals, evenness, EF/race models | `Units.kt` (`Format`, `WorkoutType`, extensions), `Models.kt` (`EfficiencyFactor`, `EfVerdict`, `RacePredictor`), `TrainingAssessment.kt`, `LapClassifier` consumers, `ActivitySurface`, `BestEffortFinder`, `IntervalAnalysis`, `Evenness`, `EfficiencyComparison`, `Aggregates` |
| `.strava.analysis.performance` | Per-run performance metrics and comparisons | `CleanRun`, `Common` (`PerformanceAlgorithm`, `Stats`, `DifferenceTrend`), `Comparable` (`ComparableRuns`), `RunComparison`, `RepComparison`, `EfIndex`, `SteadyAndDrift`, `Durability`, `Intervals` (`HeartRateRecovery`, `IntervalPerformance`), `Power` (`PowerEfficiency`, `CriticalSpeed`), `Zones`, `TerrainComparison`, `ElevationQuality` |
| `.strava.analysis.terrain` | Terrain classification and OSM check | `Terrain.kt` (`TerrainClassifier`, `TerrainGap`), `OsmTerrain` (`OsmTerrain`, `OsmWaySource`) |
| `.strava.spi` + `.strava.usecase` | Ports and sync/fetch/backfill/OAuth use cases | `ActivityRepository`, `StravaApiClient`, `StravaTokenRepository`; `SyncStravaDataImpl`, `FetchAllHistoricalDataImpl`, `FetchRemainingDataImpl`, `BackfillLapsDataImpl`, `BackfillStreamsDataImpl`, `ExchangeStravaCodeImpl` |
| `.load` | Training load and response analysis | `Load.kt` (`Trimp`, `HardSession`, `DailyLoad`, `Rolling`, `Ewma`, `OwnBand`, `Weekly`, `Progression`), `Signals.kt` (`FatigueSignals`, `SessionReadiness`, `DailyDeviation`), `Response.kt` (`ResponseAnalyzer`, `RestDays`, `LongRunDuration`), `Model.kt` (`FitnessFatigue`, `RecoveryForecast`), `Effects.kt` (`Deload`, `FatigueAdjusted`, `BlockEffect`, `Frequency`, `Detraining`, `AdaptationLag`), `Components.kt`, `Blocks.kt`, `Calibration.kt`, `MorningAfter.kt`, `Statistics.kt` |
| `.garmin.domain`, `.garmin.spi`, `.garmin.usecase`, `.garmin.recovery`, `.garmin.matching`, `.garmin.projection` | Garmin records/endpoints, ports, range sync/retry, recovery analysis, Strava↔Garmin matching, Garmin-only activity projection | `GarminRecords.kt` (endpoint constants, records, `GarminSource`), `GarminRangeSync`, `GarminRetry`, `Baseline`, `Recovery`, `Analyses`, `Daily`, `History`, `HrvClassifier`, `Period`, `GarminActivityMatcher`, `GarminActivityProjection` |
| `.coach` | Daily Advisor and weekly planner (deterministic decision engines) | `DailyAdvice.kt` (`DailyAdvisor`, `CoachInput`, `DailyAdvice`), `WeeklyPlan.kt` (`WeeklyPlanner`, `WeeklyPlan`), `DailySnapshot.kt` (snapshot model + repository port), `PainSignal`, `BreakState` |
| `.plan` | Owner's weekly plan and month calendar | `Plan.kt` (`PlannedKind`, `PlannedSession`, `PlanMath`, `PlanDescription`, `PlanTargetPace`), `PlanCalendar.kt` |
| `.physiology` | Physiology parameters, overrides, zones | `Physiology.kt` (precedence manual > Garmin > estimate), `PhysiologyZones.kt` (`PhysiologyZones.hrSet/hr/pace`), `PhysiologyRepository.kt` |
| `.race` | Race prediction, pacing, readiness, history, terrain pacing | `Race.kt` (`RaceConfig`, `Races`, `Anchors`, `Prediction`), `Model.kt` (`RaceModelFitter`), `Plan.kt` (`Pacing`, `PacePlan`, `GoalFeasibility`), `Readiness.kt` (`RaceReadiness`, `RaceWeek`), `Accuracy.kt`, `History.kt`, `TerrainPacing.kt`, `RaceProgress.kt`, `Candidates.kt`, `PredictionLog.kt`, `RaceGoalRepository.kt` |
| `.patterns` | Automatic training-pattern detection (six patterns, comparability, Holm correction) | `Patterns.kt` (`PatternDetector`, `PatternConfig`, `PatternReport`) |
| `.explain` | Deviation explanations and recovery/load attribution | `Deviations.kt` (`DeviationDetector`), `RecoveryLoad.kt` (`AcuteLoadAssessor`) |
| `.evidence` | One vocabulary and statistics for confidence | `Evidence.kt` (`Evidence`, `Conclusion`, `EvidenceStats`, `Conclusions`), `EvidenceText.kt` |
| `.pain` | Pain journal domain and analysis | `Pain.kt` (`PainEntry`, `PainSpot`, `PainTrend`, `PainRepository`), `PainAnalysis.kt` (`PainAnalysis`, `PainLoad`) |

**Rule:** when a verdict about a run/period exists, it lives once in `core` (e.g. `Evenness`, `HrZones.resolveMaxHr`,
`HrvClassifier`, `ComparableRuns`/`RunComparison`, `HardSession`/`toSessionClass`, `Physiology`/`PhysiologyZones`,
`Conclusions`). Pages/services call those instead of re-implementing thresholds or formatting verdicts.

## Runner packages (`runner/src/main/kotlin/com/running`)

| Package | Responsibility | Key files |
|---|---|---|
| `.` | Spring Boot entry point | `Application.kt` |
| `.config` | Wiring, properties, security, startup jobs | `AppConfig.kt` (use case beans), `GarminConfig.kt`, `SecurityConfig.kt`, `StartupSync.kt`, `StravaProperties.kt`, `GarminProperties.kt`, `WeatherProperties.kt`, `WeatherConfig.kt`, `DailySnapshotProperties.kt`, `AppSecurityProperties.kt` |
| `.analysis` | Assembly services (read stored data, call core, build page models, cache per tenant/revision) | `LoadService`, `RecoveryService`, `DailyRecommendationService`, `WeeklyPlanningService`, `PlanService`, `CalendarService`, `RaceService`, `PerformanceService`, `RunComparisonService`, `PeriodComparisonService`, `TrainingRatingService`, `SessionKindService`, `TerrainService`, `PainService`, `PatternService`, `DeviationService`, `BlockService`, `BestEffortService`, `PhysiologyService`, `PhysiologyOverrides`, `DailySnapshotService`; builders (`*Page.kt`, `*Text.kt`, `WeeklyPageBuilder`); prompts (`AiAnalysisService`, `PagePromptService`, `PromptContext`) |
| `.frontend` | MVC controllers for pages/actions + shared view advice | `FrontendController` (`/`, `/activities`, `/activity/{id}`, `/pbs`, `/ai`, export, sync POSTs), `TodayController`, `HistoryController`, `WeeklyController`, `PlanController`, `CalendarController`, `BlocksController`, `PerformanceController`, `RunComparisonController`, `RecoveryController`, `LoadController`, `PatternController`, `DeviationController`, `RaceController`, `PainController`, `TerrainController`, `PhysiologyController`, `CoachController`, `AiController`, `Navigation`, `ChartMarkers`, `PerfDates` (in analysis) |
| `.ai` | In-app AI answer client, model allowlist, guardrails | `AiChatService`, `LangChain4jAiChat`, `AiModelCatalog`, `AiConfig`, `AiProperties`, `AiFailure`, `AiMessages` |
| `.strava.adapter` / `.strava.db` / `.strava.scheduler` | Strava REST client, OAuth controller, rate budget, sync coordinator, JPA entities/repos, scheduler | `StravaApiClientImpl`, `StravaOAuthController`, `StravaRateBudget`, `StravaSyncCoordinator`, `ActivityEntity`/`ActivityRepositoryImpl`, `StravaTokenEntity`/`StravaTokenRepositoryImpl`, `StravaSyncScheduler` |
| `.garmin.adapter` / `.garmin.db` / `.garmin.scheduler` / `.garmin.web` | Garmin HTTP client, token provider, sync coordinator/projector/redactor, JPA entities/repos, scheduler, sync controller/view | `GarminApiClientImpl`, `GarminTokenProvider`, `GarminSyncCoordinator`, `GarminActivityProjector`, `GarminEntities`/`GarminRepositoryImpl`, `GarminSyncScheduler`, `GarminSyncController`, `GarminSyncView`, `GarminKeyBanner` |
| `.coach.db`, `.plan.db`, `.pain.db`, `.physiology.db`, `.race.db`, `.settings.db` | Small JPA adapters for owner data | `DailyAdviceSnapshotEntity`/repository, `PlannedSessionEntity`, `PainEntryEntity`, `PhysiologyEntity`, `RaceGoalEntity`, `RacePredictionLogEntity`, `AppSettingEntity` |
| `.tenant` / `.tenant.db` / `.tenant.web` | Multi-user (behind `app.multi-user.enabled`, default false): control DB, users, tenant routing, provisioning, reset/backup, data mode/capability gating, admin/settings/onboarding controllers | `MultiUserConfig.kt` (all beans), `TenantContext`/`TenantContextFilter`, `TenantRoutingDataSource`, `TenantRegistry`, `TenantProvisioner`, `TenantReset`, `DataMode`/`Capabilities`, `AdminUsers`, `TenantStravaOAuthController`, `SettingsController`, `SetupController`, `RegisterController`, `OwnerSettingsController`, `AdminUsersController`, `BackfillController` |
| `.scheduler` | Small startup helper | `StartupJobs.kt` |

## Wiring (`config/AppConfig.kt`)

- `AppConfig` creates the `core` use cases from SPI beans: `syncStravaData`, `fetchAllHistoricalData`,
  `fetchRemainingData`, `backfillLapsData`, `backfillStreamsData`, `exchangeStravaCode`, Garmin sync/backfill, and the
  Strava/Garmin coordinators (`StravaSyncCoordinator`, `GarminSyncCoordinator`, `StravaRateBudget`, `BackfillGate`).
- `GarminConfig` provides the Garmin `Clock`, HTTP client/retry, token provider, projector and sync services.
- `MultiUserConfig` only contributes its beans when `app.multi-user.enabled=true`; with the flag off the app is
  single-user and `TenantContext.current()` is `null` (single-user cache keys use the null tenant).
- Repositories are Spring Data JPA interfaces in `*/db` implemented by `*RepositoryImpl` classes that implement the
  `core` SPI interfaces. `DataRevision` is an optional dependency so unit tests can construct adapters without Spring.
- Services are plain Spring `@Service` classes. `runner/src/test` uses hand-built services with
  `FakeActivityRepository` and fakes (no Spring context for most tests); ITs under `runnertenant` use Spring/test DB.

## Request and data flows

### Page request (read-only, computed on demand)

```
HTTP GET → controller (frontend/*Controller)
        → analysis service (loads stored data + cached per-run analyses)
        → core rules/algorithms (single source of truth)
        → page builder (*Page.kt / *Text.kt) builds view model + Dutch formatting
        → Thymeleaf template (layout.html + fragments.html + route template)
        → Chart.js via window.RC.timeChart (charts.js) / plain Chart.js
```

Most pages compute on demand; derived objects are cached per tenant/day/data revision (see below). Only explicit
`POST` endpoints mutate state (save plan, log pain, set physiology override, save/delete goal, sync/backfill, AI
answer). `GET` endpoints are read-only; `NoStateChangingGetTest` guards this.

### Strava sync/fetch

`StravaOAuthController` (`/auth/strava`, `/callback`) exchanges the code via `ExchangeStravaCode`.
`FrontendController` POSTs (`/sync`, `/fetch-all`, `/fetch-remaining`, `/backfill-streams`, `/backfill-laps`) call the
use cases through `StravaSyncCoordinator` (one Strava operation at a time per tenant) and `StravaRateBudget` (journal
of Strava rate limits). Adapter: `strava/adapter/StravaApiClientImpl` (base `https://www.strava.com/api/v3`, JSON →
domain) + `StravaTokenRepositoryImpl`; persistence: `ActivityRepositoryImpl`/`ActivityEntity` (activities, streams,
laps, sync status). `StravaSyncScheduler` runs daily per config (`strava.sync.cron`) and once after startup via
`StartupSync` (delay/min-interval guard). Writes bump `DataRevision`.

### Weather enrichment
`OpenMeteoClient` implements the core `WeatherProvider` port; `SyncStravaDataImpl` attaches weather best-effort to
new/detail-fetched activities and `WeatherBackfillService`/`WeatherBackfillScheduler` fill missing weather after
startup and nightly per tenant. Weather columns are nullable on `ActivityEntity`; failures never break a sync.
`IntervalPerformance.analyze` applies the same `Wind.routeEffect` to each rep's GPS slice (`RepWind.kt`), so
`/performance/run` shows wind per rep and — only with the query flag `wind=true` (checkbox in the intervals section, default off; the weather metric itself stays visible) — a separate wind-adjusted pace (`RepRow.wind`, `RepRow.windAdjustedPace`,
`repWindSummary`) and deviations can use it per rep. Route estimates carry `WindConfidence`/`WindLimit` flags
(from GPS quality, gusts/crosswind and the single start-hour weather); a straight start-to-end fallback is marked
LOW and warns about loops/out-and-back, and low-confidence wind is not presented as a possible deviation cause.

### Garmin sync

`garmin/adapter/GarminApiClientImpl` calls the Garmin Connect personal API endpoints declared as `EP_*` constants in
`GarminRecords.kt` (daily summaries, sleep, HRV, Body Battery, activity search, HR zones). `GarminTokenProvider`
resolves/validates the personal API key (encrypted per tenant when multi-user is on), `GarminRangeSync` syncs chunks
with `GarminRetry`, `GarminRepositoryImpl` stores each row with `GarminSource` provenance and raw payloads.
`GarminSyncCoordinator` allows one run per tenant and optionally triggers `GarminActivityProjector` after sync (in
GARMIN-only mode, projects Garmin activities into the `activities` table). Controllers: `GarminSyncController`
(`/garmin/sync`, `/garmin/backfill`, `/garmin/status`, `/garmin/progress`, match review/report) and
`RecoveryController` (`POST /recovery/garmin-update`). `GarminSyncScheduler` runs on `garmin.sync.cron` and at startup.

### Daily advice → weekly plan → pages → prompts

```
LoadService (load overview + recovery) ─┐
PlanService (owner's plan) ─────────────┤
RaceService (race advice/condition) ────┼→ DailyRecommendationService builds CoachInput
PainService (pain signal) ──────────────┘   → core DailyAdvisor.recommend(CoachInput) = DailyAdvice
                                              ├→ TodayController /today + DailyAdvicePageBuilder
                                              ├→ DailySnapshotService stores immutable snapshot (history page)
                                              └→ WeeklyPlanningService uses same input + WeeklyPlanner
                                                 → WeeklyController /week, CalendarService /calendar
```

`DailyRecommendationService` decides nothing; all thresholds/reason texts live in `core` `DailyAdvice.kt`.
`WeeklyPlanningService`/`WeeklyPageBuilder` use `WeeklyPlanner` and `DailyAdvisor` helpers so daily and weekly agree.
`PagePromptService` builds one prompt context per page for the "Vraag AI" panel; `AiAnalysisService` formats the
prompt text with provenance labels. `AiChatService` forwards a prompt to the configured provider only under
guardrails (`docs/ai-integration.md`).

### Analysis services and caches

Long-running analyses are cached in `ConcurrentHashMap<TenantKey<...>, ...>` keyed by today/params/revision:
`LoadService` (base, per-session TRIMP), `RecoveryService` (reports), `PerformanceService` (per-run analysis +
report), `RaceService`, `BestEffortService`, `ElevationAssessments`, `PhysiologyOverrides` (60 s TTL), plus
`PersonalBaselines` static cache. Every stored-data write calls `DataRevision.bump()`, which increments the
per-tenant revision and triggers registered listeners (`evict(tenant)`) to clear superseded entries. Each service
includes `revision` in its cache key. Multi-user isolation comes from `TenantKey.of(...)`; never cache across tenants
without a tenant key.

### Background jobs

- `WeatherBackfillScheduler`: nightly cron + startup backfill of missing weather per tenant, idempotent.
- `StravaSyncScheduler` / `GarminSyncScheduler`: cron + startup (background, guarded by token/key presence;
  `StartupSync` delay/min-interval).
- `DailySnapshotScheduler`: startup capture + optional cron (`daily.snapshot.*`), idempotent per date, runs per
  tenant via `TenantJobRunner`.
- Race prediction log (`race.log-cron` in `application.yml`) recorded via `RaceService` / `RaceController`.
- All scheduled jobs use `TenantJobRunner.runPerTenant` so multi-user processes each tenant in its own context and
  pauses between tenants (owner first). Startup delay helper: `scheduler/StartupJobs.kt`.

## Build, test and checks

```bash
# compile / core tests / all tests (must run on Java 23)
JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:test
JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :runner:compileKotlin

# dev run on H2 (file data/running.mv.db) or default Postgres
./gradlew :runner:bootRun -Dspring.profiles.active=dev
docker compose up -d && ./gradlew :runner:bootRun

# refresh generated context index
python3 tools/context/build_context.py
python3 tools/context/build_context.py --check
```

Config keys live in `runner/src/main/resources/application.yml` (Postgres default, port 8080, fixed locale `en` for
Thymeleaf numbers, Hikari pool 2) and `application-dev.yml` / `application-prod.yml`. `.env` is auto-loaded from the
project root by the convention plugin. Sensitive/property types: `StravaProperties`, `GarminProperties`,
`MultiUserProperties`, `AppSecurityProperties`, `AiProperties`, `DailySnapshotProperties`.

## Conventions that matter

- **No Spring in `core`**; no Jackson beyond annotations; no database access in `core`.
- **One source of truth** for verdicts/formulas in `core`; pages build view text, not thresholds. Check
  `CentralDefinitionsTest` when touching shared definitions.
- **Units**: distance m, time s, speed m/s, pace 1000/speed s/km, HR bpm, cadence Strava per-foot (display ×2 spm),
  start time stored UTC with timezone string; streams stored as JSON text; best efforts/splits computed on demand.
- **Formatting**: use `Format`/`PerfDates` for Dutch numbers and dates; Thymeleaf locale is fixed `en` so decimal
  point comes from the app formatting helpers, not locale.
- **Docs**: active docs only in `docs/README.md`; `docs/archive/` is frozen history and must not be edited.
  `docs/improvement-plan.md` is the only open-work list; deliberate limitations must not be re-proposed.
