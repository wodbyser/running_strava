# Data, persistence and multi-user

## Storage model

- **Database:** PostgreSQL 17 (prod/default) or H2 file in dev (`data/running.mv.db`, PostgreSQL compatibility mode,
  `spring.profiles.active=dev`). Hibernate `ddl-auto: update` creates/migrates tables (no Flyway — decision D8;
  never add it). Schema changes are **additive and nullable** so existing rows stay valid.
- **Everything important is in the DB:** activities, laps, streams (JSON text), Strava tokens, raw Garmin payloads,
  Garmin daily rows, settings, plan, goals, pain, physiology overrides, daily advice snapshots. There are no uploads.
  Derived results (best efforts, splits, analysis, reports) are computed on demand and cached in memory, not stored.
- **Default config** (`runner/src/main/resources/application.yml`): datasource `DB_URL`/`DB_USERNAME`/`DB_PASSWORD`
  (default local Postgres `running`, pool max 2), port 8080, fixed Thymeleaf locale `en`, session cookie SameSite=Lax.
  Profiles: `application-dev.yml` (H2), `application-prod.yml` (PORT, INFO logging, `APP_PASSWORD` required).
  `.env` in project root is auto-loaded by `buildSrc` convention plugin. Properties classes: `StravaProperties`,
  `GarminProperties`, `WeatherProperties`, `MultiUserProperties`, `AppSecurityProperties`, `AiProperties`, `DailySnapshotProperties`.

## Entities and tables (JPA, in `runner/.../*/db/`)

| Table | Entity | Area / notes |
|---|---|---|
| `activities` | `strava/db/ActivityEntity.kt` `ActivityEntity` | Strava activity summary + detail fields; `source` null=STRAVA, GARMIN projectie has its own value; terrain columns (`terrain`, `technicality`, `terrain_source`, `terrain_confidence`, `terrain_confirmed`); `best_efforts_json`; `detail_fetched_at`; `external_id` for Garmin match; nullable `weather_*` columns (temperature, apparent temperature, humidity, precipitation, wind speed/direction/gust, condition, source) filled from Open-Meteo at the start location/hour. |
| `activity_streams` | `ActivityStreamEntity` | One row per activity, JSON text per stream (`time`, `distance`, `latlng`, `altitude`, `heartrate`, `cadence`, `velocity_smooth`, `grade_smooth`, `temp`). |
| `activity_laps` | `LapEntity` | Laps with indices, distance/time/pace/HR/cadence. |
| `sync_status` | `SyncStatusEntity` | Strava sync cursor/last sync. |
| `strava_tokens` | `strava/db/StravaTokenEntity.kt` | OAuth tokens (encrypted per tenant when multi-user is on via `SecretCipher`). |
| `garmin_daily_hrv`, `garmin_daily_sleep`, `garmin_daily_resting_hr`, `garmin_daily_body_battery`, `garmin_body_battery_sample`, `garmin_daily_stress`, `garmin_daily_steps`, `garmin_activity_ref`, `garmin_hr_zones`, `garmin_raw_payload`, `garmin_sync_status` | `garmin/db/GarminEntities.kt` | Garmin Connect data with `GarminProvenance` (`source`, `synced_at`, payload info); raw payloads stored when `garmin.store-raw-payloads=true`. |
| `daily_advice_snapshot` | `coach/db/DailyAdviceSnapshotEntity.kt` | Immutable per-day snapshot; unique `snapshot_date`; stores `advisor_version`, `load_version`, `advice_json`, `context_json`. Insert-only, first write wins. |
| `planned_session` | `plan/db/PlannedSessionEntity.kt` | Owner's weekly plan (kind/form/steps/target), one per date. |
| `pain_entry` | `pain/db/PainEntryEntity.kt` | Pain journal rows. |
| `physiology_override`, `physiology_preference` | `physiology/db/PhysiologyEntity.kt` | Manual parameter values (one row per parameter) and zone-method preference. |
| `race_goal` | `race/db/RaceGoalEntity.kt` | Race goals (distance/date/target pace/name). |
| `race_prediction_log` | `race/db/RacePredictionLogEntity.kt` | Daily logged predictions vs outcomes; unique (`log_date`, `distance_m`). |
| `app_settings` | `settings/db/AppSettingEntity.kt` | Per-tenant key/value (`data_mode`, `onboarding_complete`, encrypted Garmin key, terrain settings, ...). |

Control DB tables (multi-user only, plain JDBC via `tenant/db/ControlSchema.kt`, not JPA): `app_user`,
`invite_code`, `auth_audit`. Created by `ControlSchema.ensureDatabase`/`create` in `running_control` (never the
owner's DB).

## Repository ports and adapters

Core defines SPI ports (no Spring/JPA): `strava.spi.ActivityRepository`, `StravaTokenRepository`,
`garmin.spi.GarminRepository`, `GarminSyncStatusRepository`, `DailyAdviceSnapshotRepository` (`coach/DailySnapshot.kt`),
`PlanRepository`, `PainRepository`, `PhysiologyRepository`, `RaceGoalRepository`, `PredictionLogRepository`.
Runner implements them as Spring Data JPA interfaces + `*RepositoryImpl` classes in `*/db/` that map entities ↔
domain. Adapters take `DataRevision? = null` (optional so unit tests can construct them without Spring) and call
`bump()` on writes. `ActivityRepositoryImpl` manages activities/streams/laps/terrain; `GarminRepositoryImpl` upserts
daily records and raw payloads; `GarminSyncStatusRepositoryImpl` stores sync status.

Unit tests use in-memory fakes (e.g. `FakeActivityRepository` in runner tests); no Spring context for most tests.
Repository/adapter behavior is covered by tests such as `RepositoryRevisionTest`, `TerrainPersistenceDbTest`,
`CacheInvalidationAfterSyncTest`, `GarminRepositoryImplTest`.

## Provenance and honesty

- Activity source: Strava rows have `source = null` (legacy) or `STRAVA`; Garmin-only projected activities carry
  `source = GARMIN` and provenance in `GarminActivityProjection`. Garmin daily rows carry `GarminSource`/provenance.
- Terrain: manual confirmation (`terrain_confirmed`, `TerrainSource`/`TerrainConfidence`) is preserved by sync;
  UNKNOWN is never silently treated as ROAD. A new run without another source gets one stored default
  (`TerrainSource.DEFAULT`, road/non-technical unless changed in Instellingen); existing rows and explicit manual
  choices are never rewritten by it.
- Physiology: `ManualValue` origin MANUAL vs automatic; `Reliability` HIGH/MEDIUM/LOW; source text shown on
  `/physiology` and in prompts. Precedence in core `Physiology`: manual > Garmin > estimate.
- Daily snapshots: `SnapshotProvenance` per fact (MEASURED/CALCULATED/ESTIMATED/UNKNOWN); old snapshots are never
  rewritten when rules change (versions show which rule version produced them).
- Weather: stored per activity from Open-Meteo (external model as one hourly value at the start coordinates and hour),
  source `OPEN_METEO`. It is an external estimate, not a sensor measurement and not per point of the route; the UI
  labels it "extern weermodel". Wind confidence/limits are computed on demand in core (`WindEffect.confidence`/`limits`)
  and not persisted, so stored schema stays the same. Every
  `updateWeather` bumps `DataRevision` per activity; backfill uses `updateWeatherBatch`, which stores all updates and
  bumps `DataRevision` once at the end; `save`/`saveAll` keep stored weather when the incoming activity has none
  (summary sync never erases it). `SyncStravaDataImpl` fetches weather best-effort for new/detail-fetched non-treadmill
  activities; failures are logged and never fail a Strava sync. `WeatherBackfillService` +
  `WeatherBackfillScheduler` fill missing weather after startup (`weather.backfill.startup.*`, delay 60 s) and on
  `weather.backfill.cron` (04:45), grouped per 0.01° location bucket and month, per tenant.
- Pain: journal describes what was logged; no diagnosis or prediction.

## Caching and invalidation (`analysis/DataRevision.kt`)

- `DataRevision` is a Spring component. Per tenant (`TenantKey<Unit>`, tenant null when multi-user is off) it keeps an
  `AtomicLong` revision. `current()` is read by services and included in every cache key alongside the day and query
  params. `bump()` increments the tenant's revision, evicts `PersonalBaselines` for that tenant, and calls registered
  listeners with the tenant id; each service registers an eviction callback so old entries are removed instead of
  piling up.
- **Every write bumps:** activity/stream/lap/terrain writes, Garmin sync/upserts, physiology overrides/zone method,
  terrain settings, race goals, pain, plan. If a write path forgets `bump()`, a page can serve stale results until
  the TTL/key changes.
- Caches use `ConcurrentHashMap<TenantKey<...>, ...>` keyed with tenant + parameters/revision: `LoadService`
  (base/session TRIMP), `RecoveryService`, `PerformanceService`, `RaceService`, `BestEffortService`,
  `ElevationAssessments`, `PhysiologyOverrides` (also 60 s TTL; `save`/`reset`/`saveZoneMethod` evict + bump),
  `TerrainSettings`, `PersonalBaselines` (static cache, evicted via `DataRevision`/listeners). `AnalysisServices`
  tests and `TenantCacheTest`/`AggregateCacheTest`/`RecoveryCacheTest` guard the behavior.
- **Never cache without a tenant key** when multi-user is possible. Multi-user isolation depends on `TenantKey`; a
  cache filled for tenant A must never be served to tenant B.

## External integrations

### Strava (activities, laps, streams, best efforts)
- Adapter: `strava/adapter/StravaApiClientImpl` (base `https://www.strava.com/api/v3`, JSON → domain; endpoints in
  `StravaApiClient` port). OAuth via `StravaOAuthController` or `TenantStravaOAuthController` (`/auth/strava`,
  `/callback`) → core `ExchangeStravaCode`; token storage via `StravaTokenRepository`.
- Use cases in `core/strava/usecase`: `SyncStravaData`, `FetchAllHistoricalData`, `FetchRemainingData`,
  `BackfillLapsData`, `BackfillStreamsData` (interfaces + `impl`). Runner POSTs call them through
  `StravaSyncCoordinator` (one Strava operation per tenant at a time), `StravaRateBudget` (rate-limit budget journal),
  `BackfillGate` (onboarding/backfill gate). `StravaSyncScheduler` runs daily (`strava.sync.cron`,
  default 06:00) and once after startup (`strava.sync.startup.delay` 10 s, `min-interval` 10 m, guarded by token
  presence). Strava stays source of truth for activities/laps/streams once connected.

### Open-Meteo (weather per activity)
- Port in core: `weather/WeatherProvider` (`range`, `at`). Adapter: `runner/weather/OpenMeteoClient` (no API key;
  archive API for runs older than 5 days, forecast API for recent ones, hourly fields with `timezone=auto`), built by
  `WeatherConfig` with a dedicated `RestClient` and connect/read timeout (`weather.timeout`, default 10 s). Config
  `weather.*` in `application.yml`; disable with `weather.enabled=false` (removes the provider, service and backfill
  scheduler) or `weather.backfill.enabled=false` alone.

### Garmin (daily recovery/physiology data)
- Adapter: `garmin/adapter/GarminApiClientImpl` (endpoints as `EP_*` constants in `core/garmin/domain/GarminRecords.kt`,
  base `https://personal.connectapi.garmin.com` configurable via `GARMIN_PERSONAL_API_BASE_URL`), `GarminTokenProvider`
  (decrypts per-tenant key when multi-user on; validates), `GarminRangeSync` + `GarminRetry` (chunks, retries,
  progress), `GarminRepositoryImpl` (upserts + raw payloads), `GarminActivityMatcher` (matching Strava↔Garmin
  activities: tiers/strength/thresholds, review UI), `GarminActivityProjector` (projects Garmin activities into
  `activities` in GARMIN mode), `GarminSyncCoordinator` (one run per tenant, optionally projects after sync).
  Controllers: `GarminSyncController` (`/garmin/sync`, `/garmin/backfill`, `/garmin/status`, `/garmin/progress`,
  `/garmin/matches/review`, `/garmin/matches/report`). `GarminSyncScheduler` daily (`garmin.sync.cron` 06:30) and
  startup (`garmin.sync.startup.*`). Config keys under `garmin.*` in `application.yml` (enabled, api-key, store raw
  payloads, sync overlap, backfill chunk/pause, retry, recovery sleep target, performance zone set, load/race
  thresholds, race log cron). Detailed status and open items: `docs/garmin-status.md`.

## Schedulers and jobs

- Config in `application.yml`: `strava.sync.cron`, `garmin.sync.cron`, `daily.snapshot.cron` (07:05),
  `garmin.race.log-cron` (07:00), `weather.backfill.cron` (04:45), startup delays (`*.startup.enabled/delay`).
  Classes: `StravaSyncScheduler`, `GarminSyncScheduler`, `DailySnapshotScheduler`, `WeatherBackfillScheduler`, race
  prediction logging via `RaceService`/`RaceController`.
- **Multi-user:** every job runs via `TenantJobRunner.runPerTenant(name) { ... }` (extension on
  `ObjectProvider<TenantJobRunner>`): active tenants strictly sequential, OWNER first, configured pause
  (`app.multi-user.tenant-pause`, default 5 s) between tenants, failures logged per tenant without aborting others.
  Flag off: the runner bean does not exist and the block runs once.
- Startup sync uses `scheduler/StartupJobs.kt` delay/min-interval guard; snapshot capture at startup is idempotent
  per date. Read `docs/multi-user-status.md` before touching schedulers.

## Multi-user architecture (behind `app.multi-user.enabled`, default false)

**Read `docs/multi-user-status.md` and `docs/archive/multi-user-design.md` before changing `SecurityConfig`, the
datasource/JPA setup (`ddl-auto`, any `DataSource` bean), or schedulers.** Owner-safety rules (never migrate/reuse
the owner DB, never drop a database, OWNER always refused for disable/delete) are binding.

- **Flag off (default, also production currently):** single-user app. `MultiUserConfig` beans (conditional on
  `app.multi-user.enabled=true`) do not exist; `SecurityConfig` permits all requests when `APP_PASSWORD` is blank,
  otherwise form login with `InMemoryUserDetailsManager` (`AppSecurityProperties`). `TenantContext.current()` is null,
  `TenantKey` tenant is null, `TenantCapabilities` answers BOTH. Keep this path working (`FlagOffContextTest`,
  `OwnerSafetyTest`, etc.).
- **Flag on:** separate control DB (`APP_CONTROL_DB_URL` or derived `running_control`) with users/invites/auth audit
  and one database per user (`running_u_<id>`). `MultiUserEnvironmentPostProcessor` forces
  `spring.jpa.hibernate.ddl-auto=none` and disables Hibernate JDBC metadata access; `TenantSchemaUpdater` updates
  schemas per tenant DB. `TenantProvisioner` creates a tenant DB; `TenantRegistry` holds the in-memory list
  (OWNER first, resolution never queries DB); `TenantContextFilter` (last in security chain) resolves tenant from
  authenticated `AppUserPrincipal` only, binds `TenantContext.asTenant(...)` for the request, invalidates sessions
  for disabled users. `TenantRoutingDataSource` (fail-closed: no tenant → exception) routes to the owner pool or a
  per-tenant Hikari pool (same credentials as owner, different DB). Code reading multiple tenants in one web request
  must use a fresh thread (open-in-view EntityManager keeps the request thread's connection — see `AdminUsers`).
  Secrets (Garmin key, tokens) encrypted with `SecretCipher` (`APP_TENANT_SECRET_KEY`; missing/malformed key stops
  startup); `OAuthState` signs OAuth state; `SignupGuards`/`SingleUseInvites`/`InviteCodes` enforce single-use invite
  codes; `OwnerBootstrap` creates/keeps OWNER; `AdminUsers`/`AdminUsersController` manage users/invites (OWNER only via
  `/admin/**` role check; disable/delete revokes sessions, delete calls Strava `oauth/deauthorize` first then
  archives DB by rename; never drops DBs). `TenantMode`/`DataMode` (`STRAVA`/`GARMIN`/`BOTH`) stored in
  `app_settings` once at end of onboarding (`complete`, owner always BOTH and never reads app_settings);
  `DataModeGuard` and `ModeGuardedStravaClient` block Strava calls for GARMIN-only tenants;
  `CapabilityMatrix`/`TenantCapabilities`/`CapabilityInterceptor` hide or redirect pages and attach partial notes
  (`docs/multi-user-capabilities.md`). `SettingsController`/`OwnerSettingsController`/`SetupController`/
  `RegisterController`/`BackfillController` handle per-user settings/onboarding/backfill; `TenantReset` resets a
  tenant's data; `TenantBackfill` drives onboarding backfill. `TenantJobRunner` runs jobs per tenant.
  `deploy/backup.sh` + `deploy/install-systemd.sh` back up all databases nightly; `/admin/users` only with flag and
  `OWNER` (404 otherwise).
- **Tests:** `runner/src/test/kotlin/com/running/tenant/` includes unit tests and Spring ITs (`IsolationIT`,
  `ModeIsolationIT`, `MultiUserBootIT`, `OnboardingIT`, `AdminUsersIT`, `MultiUserIT`, `OwnerSafetyTest`,
  `FlagOffContextTest`, `TenantRoutingDataSourceTest`, ...). When changing tenant code, run the full
  `:runner:test` (including ITs) against Java 23.

## Database safety in day-to-day commands

- `docker compose down -v` deletes volume `running_pgdata` shared by root compose and `deploy/docker-compose.yml`:
  **never run it on the server / with production data**. Deploy scripts and runbooks: `deploy/DEPLOY.md` (Windows),
  `deploy/LINUX.md`, `deploy/START-STOP.md`.
- Login/session: `SecurityConfig` + `AppSecurityProperties` (`app.security.*`), CSRF disabled on purpose (plain
  Thymeleaf forms), session cookie SameSite=Lax. Public URL: only `STRAVA_REDIRECT_URI`.
