# Running AI Coach: Documentation

Start here when you need documentation. Only the files listed under **Active** are current. Everything in
[`archive/`](archive/README.md) is a frozen historical record: read it only when a task names it.

## Active documents

| Document | Content | Read when |
|---|---|---|
| [`../AGENTS.md`](../AGENTS.md) | Architecture, build/run, endpoints, deployment, rules | Always, first |
| [`../README.md`](../README.md) | Quick start for humans | Setting up the app |
| [`ui-guidelines.md`](ui-guidelines.md) | Binding UI/layout/wording rules (owner feedback) | Any template or page change |
| [`improvement-plan.md`](improvement-plan.md) | **The only current list of open improvements** (no open active items; deliberate limitations listed below) | Deciding what to build next |
| [`improvement_prompt.md`](improvement_prompt.md) | Reusable prompt for a deep improvement/quality audit (writes a new dated report; archived audits are not overwritten) | Starting a new improvement audit |
| [`ai-integration.md`](ai-integration.md) | In-app AI answer: provider, free models, limits, privacy | AI prompt/answer work |
| [`garmin-status.md`](garmin-status.md) | Garmin integration: what is built, versions, what is left | Garmin sync or physiology work |
| [`multi-user-status.md`](multi-user-status.md) | Multi-user: state, flag, pre-launch checklist | Tenant, security, admin, launch work |
| [`multi-user-capabilities.md`](multi-user-capabilities.md) | Which page needs which data source (`STRAVA`/`GARMIN`/`BOTH`) | Capability matrix work |

Open work lives in `improvement-plan.md`; do not add a second "ideas" or "TODO" file. Completed audits, implementation
reports, prompts and designs are frozen in `archive/`:
[`archive/improvement-plan2.md`](archive/improvement-plan2.md) (audit 17 December 2026),
[`archive/improvement-plan.md`](archive/improvement-plan.md) (earlier plan history),
[`archive/verified-improvement-audit.md`](archive/verified-improvement-audit.md) and
[`archive/verified-improvement-implementation.md`](archive/verified-improvement-implementation.md) (IMP-01 to IMP-06,
done 22 December 2026), [`archive/improvement-audit-2026-12-23.md`](archive/improvement-audit-2026-12-23.md)
(AUD-01 to AUD-04, done 23 December 2026), [`archive/improvement-audit-2026-12-24.md`](archive/improvement-audit-2026-12-24.md)
(AUD-05 to AUD-11, done 25 December 2026) and [`archive/multi-user-design.md`](archive/multi-user-design.md)
(multi-user design, built; flag off). A new audit is started with [`improvement_prompt.md`](improvement_prompt.md),
which writes a new dated report (`docs/improvement-audit-YYYY-MM-DD.md`); once implemented, that report moves to
`archive/`. Completed feature documents are frozen too: the weekly planner
specification and validation in [`archive/weekly_recommendation.md`](archive/weekly_recommendation.md), and the
terrain-aware/GAP requirements in [`archive/GAP_improvements.md`](archive/GAP_improvements.md).

## Modules

| Module | Responsibility | Depends on |
|---|---|---|
| `core/` | Domain models (`Activity`, `Lap`, `ActivityStream`, `BestEffort`), analysis logic (`LapClassifier`, `WorkoutStructure`), use cases (sync, fetch, backfill, OAuth exchange), SPI ports (`ActivityRepository`, `StravaApiClient`, `StravaTokenRepository`). **No Spring.** | Jackson annotations only |
| `runner/` | Spring Boot app: Strava REST client, JPA adapters, analysis services (`CoachService`, `PeriodComparisonService`, `AiAnalysisService`), Thymeleaf controllers and templates, scheduler. | `core` |
| `buildSrc/` | Convention plugins (`kotlin-module`, `spring-boot-module`; `.env` loading, default profile). Do not change the JVM target: build on Java 23. | – |

Rule: pure calculation logic belongs in `core` so it can be unit-tested without Spring.

## Data pipeline

```
Strava API ──► StravaApiClientImpl (JSON → domain)
          ──► use cases (core) ──► ActivityRepositoryImpl (JPA entities, PostgreSQL/H2)
          ──► services / controllers (runner) ──► Thymeleaf + Chart.js
                                              └─► AiAnalysisService (copy-paste prompts)
```

Garmin Connect is a second source for daily physiology (HRV, resting HR, sleep, Body Battery, stress, HR zones).
Strava stays the source of truth for activities, laps, streams and best efforts. See `garmin-status.md`.

### Units and conventions

| Quantity | Stored as | Notes |
|---|---|---|
| Distance | m (Float) | |
| Time | s (Int), moving and elapsed | |
| Speed | m/s (Float) | pace = 1000 / speed s/km |
| Heart rate | bpm (Float/Int) | |
| Cadence | Strava value **per foot** | real running cadence = ×2 (spm) |
| Start time | `TIMESTAMP WITH TIME ZONE`, read back as UTC | the activity's local zone is in the `timezone` string, e.g. `(GMT+01:00) Europe/Brussels` |
| Streams | JSON text per stream (time, distance, heartrate, cadence, …) | |
| Best efforts / splits | **not persisted** | computed on demand |

## Metric classes

Every output shown to the user or put in a prompt belongs to one of these classes.

| Class | Meaning | Standard |
|---|---|---|
| A | Direct measurement (Strava) | shown faithfully, correct units |
| B | Deterministic derivation (pace, totals) | mathematically exact |
| C | Established model (Riegel, Karvonen) | correctly implemented + limitations shown |
| D | App heuristic (lap classification, max-HR estimate, profile labels, verdicts) | tested, thresholds marked UNVALIDATED, uncertainty visible ("schatting", "automatisch herkend") |
| E | AI prompt text | complete data with units and definitions; heuristics labelled as app estimates |

## Build and test

```bash
JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:compileKotlin
```

See the root `AGENTS.md` for running the app, its endpoints and database setup.
