# Multi-user Progress

> **Archived 2026-12-05.** The feature is complete. Current status and the pre-launch checklist: [`docs/multi-user-status.md`](../multi-user-status.md).

Single source of truth for where this feature stands. **Read this first, update it last.**
Full design and rationale: `docs/multi-user-design.md` (self-contained, no session context needed).
Prompt to start a fresh agent on the next phase: `MULTI_USER_PROMPT.md` (same prompt every time).

**Last updated:** 2026-11-19 by: Phase 7 session (partial: session invalidation, delete-user, redaction audit; flag removal deliberately NOT done, needs owner sign-off). Earlier: Phase 6 session (`/admin/users`, single-use invites, compose env, backup-all in the nightly unit, status, docs). Phase 6 is APPROVED (owner, 2026-11-19). The real Strava / Garmin / Funnel checks stay in the pre-launch test.

## Next session starts here

- **Next action:** Phase 7 is APPROVED (all phases done). Done: session invalidation on disable, delete-user, static log-redaction audit, final performance comparison. Owner decision 2026-11-19: keep the flag-off path (see below). Earlier open list: (a) owner decides whether/when to remove the flag-off path + `InMemoryUserDetailsManager` (not done: it is the owner's safety net and the flag is still off in production); (b) final performance comparison vs Phase 0 on a restored copy; (c) owner sign-off. Phase 7 facts: `TenantContextFilter` now invalidates the session and expires the `remember-me` cookie of a disabled tenant (still answers 403); `AdminUsers.delete` = Strava `oauth/deauthorize` first (failure aborts, nothing changes), then `TenantReset.archive` (rename to `running_u_<id>_old_<ts>`, no new DB, same guards as reset), user row kept with status `DELETED` (name stays reserved, login impossible); `POST /admin/users/{u}/delete` needs the typed name, OWNER refused in service + controller; the owner drops the archive by hand within 30 days after a dump. The real Strava deauthorize call is untested against Strava (mocked in `AdminUsersIT`): check it in the pre-launch test. Earlier text:  Before any real user: the owner does the pre-launch test; the systemd units are NOT installed on this laptop (checked), so the nightly all-databases backup only exists after `bash deploy/install-systemd.sh` on the machine that serves the app. **Postponed by the owner to the pre-launch test, before inviting anyone (not blocking Phases 5-7):**
  1. Real Strava round trip: run the app locally with the flag on against a restored copy (`APP_MULTI_USER_ENABLED=true`, `APP_TENANT_SECRET_KEY`, `APP_SIGNUP_CODE` from `.env`, `STRAVA_REDIRECT_URI=http://localhost:8080/callback` added to the Strava app's callback domain `localhost`), sign up a second person, click "Koppel Strava", finish, watch `/backfill`. Report what happened.
  2. Client IP behind Funnel: after one failed signup/login from the phone on mobile data, check `select action, username, ip from auth_audit order by id desc limit 5` in `running_control`: `ip` must be the phone's public address, not `127.0.0.1`/`172.x`. (`ClientIp` believes the last `X-Forwarded-For` entry only when the direct peer is loopback/private.)
  Also before launch: `bash deploy/backup.sh`, then a flag-on run on a restored copy, then the compose change (Phase 6).
- Phase 5 facts for the next agent:
  - Pure mapping `core/.../garmin/projection/GarminActivityProjection`; runner `GarminActivityProjector` (collision guard: never overwrites a row whose `source` is not GARMIN). Hooked as `afterRun` of `GarminSyncCoordinator` (constructor order: `afterRun` BEFORE `configured`, so the trailing lambda stays `configured`), only when the tenant mode is GARMIN.
  - Strava guard = `ModeGuardedStravaClient` (BeanPostProcessor in `MultiUserConfig`, flag on only): data calls and refresh throw `ModeMismatchException` unless the tenant's mode uses Strava; `exchangeToken` stays open (onboarding). Manual Strava routes (`/sync`, `/fetch-all`, `/fetch-remaining`, `/backfill-*`, `/coach/sync`, `/race/strava-recheck`) also answer with a flash message via `TenantCapabilities.stravaUsed()`.
  - `TenantCapabilities` (bean `tenantCaps`, always present, BOTH without a query when the flag is off) + `CapabilityMatrix`/`CapabilityInterceptor`/`UnavailableController` in `tenant/web/Capabilities.kt`; template `unavailable.html`; `capabilityNote` line in `layout.html`. Matrix doc: `docs/multi-user-capabilities.md`.
  - Dashboard/coach/activity/race templates hide Strava-only controls and links when `stravaUsed` is false; activity elevation shows `-` for GARMIN rows; `/ai` context for a GARMIN tenant states what is missing (`AiAnalysisService.NO_DATA_GARMIN`).
  - Owner decision 2026-11-19 (R14): `/ai` stays available for everybody.
  - Not done / open: no real Garmin account run (pre-launch test); `/load`, `/race`, `/pbs`, `/compare*`, `/rate-training`, `/coach` for a GARMIN tenant are only proven to render (IT), the exact numbers with real Garmin data are unchecked; `TerrainClass` treats elevation 0 as flat for GARMIN rows.
- Phase 6 facts for the next agent:
  - `tenant/AdminUsers.kt` (service: overview, disable, enable, invites listing; reads each tenant on a **fresh thread**, see design §19c #1), `tenant/web/AdminUsersController.kt`, `templates/admin-users.html`, `SingleUseInvites` in `SignupGuards.kt`, repository methods in `AppUserRepository` (`listAll`, invite claim/release/expire). `TenantEviction` bean (pool, mode, caches, Garmin token) is now shared by `TenantReset` and the disable action.
  - Disable = status `DISABLED` + removed from `TenantRegistry` + evicted; OWNER/unknown/non-active refused (403) in the service and the controller. Open sessions get 403 from `TenantContextFilter`; the session itself is only invalidated in Phase 7. Nothing is ever deleted or renamed.
  - `/admin/**` needs ROLE_OWNER (`SecurityConfig`, only with the flag on). Footer link "Gebruikers" for the OWNER only (`TenantUi.showAdmin()`, false without a read when the flag is off).
  - Deploy: `docker-compose.yml` passes `APP_MULTI_USER_ENABLED` (default `false`), `APP_SIGNUP_CODE`, `APP_TENANT_SECRET_KEY`, `APP_CONTROL_DB_URL`; `.env.example` documents them (+ `setup.sh` generates `APP_TENANT_SECRET_KEY` for NEW installs only); `running-coach-backup.service.in` runs `backup.sh` after `migrate.sh backup` (takes effect after `install-systemd.sh` is re-run); `status.sh`/`status.ps1` print "Gebruikers: N actief van M". `status.ps1`, `backup.ps1`, and the Windows scheduled task are NOT run/tested (no Windows here).
  - Owner's `deploy/.env` was only read (key names, never values) to confirm `APP_MULTI_USER_ENABLED` is absent; not edited.
- **First release with Phase 4 on the owner's DB** (flag off or on): Hibernate adds `app_settings` and `activities.source` (nullable). Verified on a restored copy: flag off = Spring Boot's own update; flag on = exactly 2 statements (`alter table if exists activities add column source varchar(16)`, `create table app_settings`). Take `bash deploy/backup.sh` first (design §11.1). Rollback = previous image, the extra table/column are ignored.
- Phase 4 facts for the next agent:
  - Modes: `DataMode`/`TenantModes`/`DataModeGuard` in `tenant/DataMode.kt`. OWNER is BOTH without a query. Mode + `onboarding_complete` live in `app_settings`, cached in memory, written once by `TenantModes.complete`. Reset evicts it.
  - **Stricter than design §9.3:** after onboarding the mode is fixed, so adding the *other* source is always 409 (not only "once data exists"). Same-source rotation (`/settings/garmin`, "Strava opnieuw koppelen") stays allowed. Strava re-link with a *different athlete* while data exists is refused.
  - `CredentialResolver` gives non-owner tenants a Garmin key only in GARMIN/BOTH; `StravaSyncScheduler` skips tenants whose mode does not use Strava (UNSET and GARMIN) and hands a tenant with `backfill.pending` to `TenantBackfill` instead of syncing unpaced. Phase 5 still has to add the throwing-stub tests and the guard in the manual `/sync`, `/fetch-all`, ... routes (they make no HTTP call today in GARMIN mode only because there is no Strava token).
  - Flag-on web layer is in `tenant/web/` (`RegisterController`, `SetupController`, `SettingsController`, `TenantStravaOAuthController`, `BackfillController`, `OnboardingGate` interceptor, `LoginAttemptFilter`, `TenantUi`). `StravaOAuthController` is now `@ConditionalOnProperty(flag=false)`; with the flag on, `TenantStravaOAuthController` replaces it (signed single-use `state`).
  - `TenantReset` (archive by rename, refuses OWNER and any DB that is not `running_u_<tenant>`) evicts the five caches/token provider via the `onReset` callback in `MultiUserConfig`. The tenant is removed from `TenantRegistry` during the rename so nothing can reconnect.
  - `TenantBackfill`: one daemon thread + `BackfillGate`; use cases are the existing `FetchRemainingData` + streams + laps backfills wrapped by `BudgetGatedStravaClient` (throws the rate-limit exception when the 70% budget is used). Known limitation: an activity whose summary was saved but whose detail call was cut off by the budget gets laps/streams later but not Strava's `best_efforts_json` (existing `FetchRemainingData` behaviour, same for the owner's manual run).
  - Invite code: `app.multi-user.signup-code` (`APP_SIGNUP_CODE`), reusable env code only (single-use codes are Phase 6). Signup username = tenant id (`^[a-z][a-z0-9_]{2,30}$`), password 10..72 bytes.
- Phase 3 facts for the next agent: `CredentialResolver` (flag off: env key; flag on: OWNER env key, other tenants a stored
  key decrypted by `SecretCipher`, no tenant = no key) is in `tenant/CredentialResolver.kt`; `TenantSettings` is the port to the
  future `app_settings` table (Phase 4 replaces `NoTenantSettings` in `MultiUserConfig`; key name `CredentialResolver.GARMIN_KEY`
  = `garmin.api_key`, store it with `SecretCipher.encrypt`). `StravaRateBudget` (fed by `StravaApiClientImpl`) and `BackfillGate`
  are beans but nothing calls `tenantBackfillAllowed()`/`runIfFree` yet: the Phase 4 per-tenant backfill must. The "key verlopen"
  banner (`GarminKeyBanner`, layout.html) has no `/settings` link yet (route is Phase 4). `evict(tenant)` exists on the four
  caches and on `GarminTokenProvider`; the Phase 4 reset must call all five.
- Phase 2 facts for the next agent: everything is in `runner/.../com/running/tenant/` (`TenantContext`+`TenantKey`,
  `TenantRegistry`, `TenantRoutingDataSource`, `TenantContextFilter`, `TenantSchemaUpdater`+`SchemaGuard`+
  `UniqueConstraintChurn`, `TenantJobRunner`, `TenantProvisioner`, `MultiUserEnvironmentPostProcessor`; flag-on wiring in
  `MultiUserConfig`). Schedulers/warm-ups reach the runner through `ObjectProvider`/an optional field, so with the flag off
  the code path is the old one. Pulled forward from Phase 3 (needed for the Phase 2 acceptance): `TenantKey` cache keys in the
  four services, and an interim guard in `GarminSyncCoordinator` (only the OWNER tenant may use the one env key).
- Provision a tenant without UI (flag on, own port, exits when done):
  `APP_MULTI_USER_ENABLED=true java -jar runner/build/libs/app.jar --provision-user=<name>` (same env as the app). The user
  gets an unusable password; a failed run leaves a PENDING row and can simply be repeated. Nothing is ever dropped.
- Test infrastructure: Testcontainers **2.0.5** (`testcontainers-postgresql`, test only). 1.x cannot talk to the current Docker engine.
  `MultiUserIT` is the base class for flag-on tests (needs Docker; image `postgres:17`).
- Owner preconditions before Phase 4: Strava subscription and Strava athlete capacity 1 → 10 (owner does these, design §19).
  `APP_SIGNUP_CODE` and `APP_TENANT_SECRET_KEY` were appended to `deploy/.env` on 2026-11-19 with the owner's explicit permission
  (random values, never printed; old file in `deploy/backups/env-before-multiuser-20261119`). Do not edit or print them.

## Hard rules for this feature (never violate)

1. The owner's database is named `running` and is never renamed, copied over, reset or dropped. The app never
   drops any database; reset/delete rename `running_u_*` databases to an archive name.
2. No code path may fall back to the owner's database when the tenant is unknown. The router throws.
3. No `user_id` column, no shared-table filtering. Isolation is database-level on purpose.
4. No reset/delete route may ever act on the OWNER tenant (server-side guard, not just hidden UI).
5. `docker compose down -v` stays forbidden (root dev compose and deploy compose share `running_pgdata`).
6. `app.multi-user.enabled` stays `false` in production until the Phase 4 gate (Strava users) or Phase 5 gate
   (Garmin users) is green. Before that it is only switched on against a restored copy. With it off the app must
   behave exactly as before: every multi-user bean is `@ConditionalOnProperty`, Spring Boot's own Hikari pool,
   `InMemoryUserDetailsManager`, `ddl-auto: update`.
7. No Flyway, no change to `ddl-auto` on the flag-off path (D8). Schema for tenant DBs comes from the same entities
   via `TenantSchemaUpdater` (design §8).
8. Never declare a `DataSource` bean (it disables Spring Boot's auto-configured owner pool). See design §5.2.
9. Never log a key, JWT, token, password or invite code.
10. Every phase ends with: `JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:test` green,
    a verified backup, and this file updated.

## Owner decisions (2026-11-17, binding)

| # | Decision | Choice |
|---|---|---|
| D1 | Isolation | One PostgreSQL database per user, one app instance |
| D2 | Registration | Invite code only (`APP_SIGNUP_CODE`) |
| D3 | Strava | Owner's Strava app + OAuth per user (per-user client id/secret is non-compliant with Strava policy: dropped) |
| D4 | Garmin-only gap | Accepted, with honest UI notices |
| D5 | Scale | 4–10 users (Strava: max 10 athletes incl. owner without Strava review) |
| D6 | Owner login | Unchanged, `APP_PASSWORD` stays authoritative |
| D7 | User store | New database `running_control` |
| D8 | Schema | **Hibernate update per database** (owner keeps `ddl-auto: update`; no Flyway). Revised by the owner 2026-11-17 |
| D9 | Rollout | Feature flag `app.multi-user.enabled`, default false; multi-user beans absent when off |
| D10 | Garmin key at rest | AES-256-GCM in the tenant DB, master key from env |
| D11 | Switching source | Only via a full guarded reset (archive DB by rename → fresh DB → re-onboard), never for the OWNER |
| D12 | Language | Dutch only |
| D13 | Owner's view of other users | Counts + last sync only, never content |
| D14 | Expired Garmin key | Banner + link to `/settings`, stored data stays, nothing deleted |

## Phase status

Status values: `NOT STARTED`, `IN PROGRESS`, `BLOCKED`, `DONE`, `APPROVED` (owner only).

| Phase | Scope | Status | Gate result |
|---|---|---|---|
| 0 | Backup/restore drill, row counts, schema snapshot, page-timing baseline, backup-all script (no code change) | APPROVED | Tests green, restore drill counts match, see log |
| 1 | `running_control`, `app_user`/`invite_code`/`auth_audit`, DB login, owner bootstrap | APPROVED | 186 runner + 434 core tests green; flag-on manual run on restored copy, see log |
| 2 | Routing datasource, fail-closed filter, Hibernate start-up, `TenantSchemaUpdater`, tenant-aware schedulers/warm-ups, provisioner CLI | APPROVED | 434 core + 220 runner tests green; zero schema statements on restored owner copy; timings equal within noise, see log |
| 3 | Per-tenant caches, Garmin token provider, coordinator, `SecretCipher`/`CredentialResolver`, Strava rate budget | APPROVED | 434 core + 241 runner tests green; flag off/on manual run on restored copy, see log |
| 4 | `app_settings` + `activities.source`, `/register`, `/setup`, Strava OAuth `state`, Strava-only users, reset | APPROVED | 434 core + 275 runner tests green; flag off/on manual run on restored copies; real Strava round trip and forwarded IP behind Funnel deliberately postponed by the owner to the pre-launch test (before inviting friends), see log |
| 5 | GARMIN-only projection, mode guard, capability matrix + UI panels | APPROVED | 438 core + 283 runner tests green; flag-off manual run on restored copy; `ModeIsolationIT` (zero Strava/Garmin calls, all pages per mode); real Garmin key run and a browser look at a Garmin tenant postponed by the owner to the pre-launch test, see log |
| 6 | `/admin/users`, backup-all nightly, deploy docs | APPROVED | 438 core + 289 runner tests green (`AdminUsersIT` 6 new); flag-off manual run on restored copy; flag-on manual run (admin page in browser, invite, disable); backup-all with control + tenant DB, tenant restore, see log |
| 7 | Hardening, session invalidation, delete-user, remove feature flag | APPROVED | 438 core + 291 runner green; perf comparison flag off/on equal; flag removal deliberately NOT done (owner asked for advice, recommendation: keep) |

## Phase 0 checklist

- [x] Fresh dump via `deploy/migrate.sh backup` (do **not** use the old untracked `deploy/running.dump`)
- [x] Restore into scratch DB `running_restore_test`; boot the current image against it
- [x] Record row counts of all tables (22 here, not 18; live and restored match)
- [x] Save `pg_dump --schema-only` of the live DB under `docs/multi-user-baseline/` (no data)
- [x] Record median timings of `/`, `/activities`, `/load`, `/race` and start-up time in "Measurements log"
- [x] `deploy/backup.sh` + `deploy/backup.ps1`: dump every `running*` DB + manifest; `migrate.sh backup` unchanged
- [x] One manual backup-all run restored (nightly wiring deliberately left to Phase 6 / owner; not wired) successfully before wiring it into the nightly timer
- [x] No file under `runner/` or `core/` changed

## Phase 1 checklist

- [x] `MultiUserProperties` (`app.multi-user.enabled` default `false`, `control-url`, `tenant-pause`)
- [x] `ControlDb` (own Hikari + `JdbcTemplate`, **not** a `DataSource` bean), only with the flag on
- [x] `running_control` auto-create (autocommit) + `CREATE TABLE IF NOT EXISTS` initializer
- [x] `AppUserPrincipal` (Serializable), `ControlUserDetailsService`
- [x] `SecurityConfig`: `InMemoryUserDetailsManager` when off (`matchIfMissing = true`), control-plane when on
- [x] `OwnerBootstrap`: create on first boot, `encoder.matches` before re-hash, refuse a 2nd OWNER
- [x] Refuse start-up with flag on + blank `APP_PASSWORD`, or flag on + H2 URL
- [x] Tests: `OwnerBootstrapTest`, `FlagOffContextTest`
- [x] Flag-off regression: existing suites pass, no connection to `running_control` at boot
- [x] Flag on against restored copy: remember-me survives a restart

## Phase 2 checklist

- [x] Boot with flag on, list every start-up connection; apply design §5.7 (`allow_jdbc_metadata_access=false`,
      `ddl-auto: none` **only on the flag-on path**)
- [x] `TenantContext` (ThreadLocal, nested-safe)
- [x] `TenantRoutingDataSource` wrapping the auto-configured pool via `BeanPostProcessor` (owner pool size stays 2)
- [x] `TenantContextFilter` after `AuthorizationFilter`, not double-registered as a servlet filter
- [x] `TenantRegistry` (in memory, owner first)
- [x] `TenantSchemaUpdater` with dry run + statement guard; **zero statements** on the restored owner copy
- [x] `TenantJobRunner`; Strava cron, Garmin cron, race-log cron, load warm-up, race warm-up through it
- [x] Garmin executor captures the tenant at submit
- [x] `TenantProvisioner` + `--provision-user=<name>` CLI; owner assertion at boot
- [x] Tests: `TenantContextTest`, `TenantRoutingDataSourceTest`, `TenantContextFilterTest`, `RememberMeTenantTest`,
      `OwnerPoolTest`, `SchemaUpdaterTest`, `OwnerTenantAssertionTest`, `IsolationIT`
      (OwnerPoolTest = `MultiUserBootIT`, RememberMeTenantTest and TenantContextFilterTest = `IsolationIT`)
- [x] Flag on, owner only: timings within 5% of Phase 0 (record numbers here)

## Phase 3 checklist

- [x] Tenant-scoped cache keys in `BestEffortService`, `PerformanceService`, `LoadService`, `RaceService` + `evict(tenant)`
- [x] Per-tenant `GarminTokenProvider` + `GarminSyncCoordinator` (+ per-tenant `isRunning`, `GarminSyncView`)
- [x] `SecretCipher` + `APP_TENANT_SECRET_KEY` (refuse to start if missing while enabled)
- [x] `CredentialResolver` (tenant setting, env key for OWNER only); `GarminProperties.configured` replaced
- [x] Garmin `AUTH` error per tenant surfaced as the "key verlopen" banner (D14); nothing deleted
- [x] Strava rate-budget counter (response headers), global backfill semaphore, tenant pause
- [x] Tests: `TenantCacheTest`, `GarminTenantKeyTest`, `GarminTenantGateTest` (per-tenant busy), `SecretCipherTest`, `StravaRateBudgetTest`, `GarminKeyBannerTest`;
      TenantJobRunnerTest and the one-tenant-fails test = `TenantRegistryAndJobsTest` (Phase 2)

## Phase 4 checklist

- [x] Owner preconditions done (Strava subscription, capacity 10, env secrets) (owner said so 2026-11-19; env secrets appended earlier)
- [x] Verified backup, then ship `AppSettingEntity` + nullable `activities.source` (null = STRAVA) (`deploy/backup.sh` 2026-11-19 14:42, restored into scratch, 22 tables identical; entities shipped to a restored copy only, never to `running`)
- [x] `/register` with invite code (env code reusable), constant-time compare, rate limit 5/15min per IP; login rate limit per (IP, username)
- [ ] ...verify forwarded client IP behind Funnel (`ClientIp` implemented and unit-tested; the real header can only be seen on the server: owner step 2 above)
- [x] `/setup` wizard (Strava button, Garmin key + Test), hidden after onboarding; never for the OWNER
- [x] Strava OAuth `state` (HMAC: tenant + session + expiry + nonce); replay rejected; Dutch message on "athlete limit" (matched on the 403 body of the token exchange; wording of Strava's real error unverified)
- [x] `DataMode` derivation + persistence; OWNER hard-coded `BOTH`
- [x] `DataModeGuard` for STRAVA mode; OAuth 409 for GARMIN mode (and Garmin 409 for STRAVA mode), see "stricter than §9.3" above
- [x] `/settings` (rotate same-source credentials) + `POST /settings/reset` (archive by rename), OWNER refused + test
- [x] First Strava backfill on the per-tenant queue with a progress page (`/backfill`)
- [x] Tests: `InviteCodeTest`, `DataModeTest`, `OwnerModeTest`, `OwnerSafetyTest`, `OAuthStateTest`, `StravaSchedulerGuardTest`; `ModeChangeGuardTest` = the garmin-only and strava-only tests in `OnboardingIT` (409 both ways, same-source rotation, reset archives) and `OwnerSafetyTest` (refuses owner DB name); `OnboardingIT` also covers signup, rate limits, state replay/other tenant, log grep for key/code/password, owner never sees setup
- [ ] Manual: one Strava-only user end-to-end with the real Strava app (owner step 1); done here instead: signup, wizard, Garmin test against the real Garmin server (fake key rejected with the Dutch message), Strava user seeded in the tenant DB: `/settings`, `/backfill`, dashboard; owner pages unchanged

## Phase 5 checklist

- [x] `GarminActivityProjector` with collision guard; matcher test (projected activity matches its own ref)
- [x] `DataModeGuard` in Strava sync/fetch/backfill/OAuth and Garmin sync
- [x] Throwing-stub tests: GARMIN mode makes zero Strava calls, STRAVA mode zero Garmin calls (`ModeGuardedClientTest`, `ModeIsolationIT`)
- [x] `TenantCapabilities` + one reusable "not available" panel (Dutch copy)
- [x] `docs/multi-user-capabilities.md` filled (pages opened per mode in `ModeIsolationIT`; no browser session on a Garmin tenant with real data)
- [x] `AiAnalysisService.buildTrainingContext` respects the mode; owner decided: `/ai` stays for everybody (design R14)
- [ ] Manual: one Garmin-only user end-to-end with a real Garmin key (pre-launch test; done here: `ModeIsolationIT` with mocked Garmin client and the real tenant DB)

## Phase 6 checklist

- [x] `/admin/users` (OWNER only): list, last login, masked key, counts, disable (+ enable), single-use invite codes (+ revoke)
- [x] Backup-all wired into the nightly timer (Linux unit template; effective after `install-systemd.sh` is re-run; Windows task documented, not run); `status.ps1`/`status.sh` show tenant count (`status.sh` snippet queries checked by hand, full `status.sh` not run; `status.ps1` not run)
- [x] Docs updated: `AGENTS.md`, `deploy/DEPLOY.md`, `deploy/LINUX.md`, `deploy/START-STOP.md`, `deploy/AGENT-PROMPT.md`
- [x] New env vars documented in `deploy/.env.example`: `APP_MULTI_USER_ENABLED`, `APP_SIGNUP_CODE`, `APP_TENANT_SECRET_KEY`, `APP_CONTROL_DB_URL`; compose passes them (flag default false)
- [x] Acceptance: backup contains all databases + manifest; restore of one tenant works (see Measurements log)

## Phase 7 checklist

- [x] Remove `app.multi-user.enabled=false` path and `InMemoryUserDetailsManager`: decided NOT to (keeps the owner's safe default and rollback; revisit only if the owner wants it)
- [x] Session invalidation on disable (`AdminUsersIT`)
- [x] Delete-user flow (real Strava call unverified): Strava `oauth/revoke`, archive by rename, owner drops archive within 30 days after a dump; OWNER forbidden
- [x] Log-redaction audit across all tenants (static grep of every log call in `runner`: no token/key/password/code value is logged; delete flow swallows the Strava exception without logging it)
- [x] Final performance comparison vs the Phase 0 baseline (Measurements log)
- [x] Owner sign-off (APPROVED 2026-11-19)

## Measurements log

| Date | What | Result |
|---|---|---|
| 2026-11-19 | Local stack (`running-db`, copy of owner data, Postgres 17), dump `deploy/backups/running-20261119-1323.dump` | 49,352,978 bytes, 85 TOC entries |
| 2026-11-19 | Row counts live vs restored (`running_restore_test`) | 22 tables identical (activities 606, activity_laps 6062, activity_streams 586, garmin_body_battery_sample 81129, garmin_raw_payload 2464, others smaller) |
| 2026-11-19 | Start-up of `running-coach:latest` (built 2026-11-18 22:02) against the restored copy, flag n/a | 6.4 s Spring "Started", /login reachable after 8 s |
| 2026-11-19 | Warm median of 5 requests via curl, session cookie, app in Docker with 2 GB, restored copy | `/` 0.117 s, `/activities` 0.096 s, `/load` 0.745 s, `/race` 1.018 s (first/cold: 0.48, 0.35, 2.78, 1.43 s). Sub-100 ms pages are noisy (range 0.06-0.15 s); judge ±5% on `/load` and `/race` |
| 2026-11-19 | Phase 2, flag ON, restored copy `running_restore_test`, local jar, owner only: start-up | 7.8-9.1 s "Started"; `Schema update 'wout': 0 statement(s)` on every boot (3 boots) |
| 2026-11-19 | Phase 2 timings, same jar, same copy, curl with session, flag ON vs OFF, 70 warm requests each, median | `/activities` on 0.173 / 0.179 s vs off 0.177 / 0.180 s; `/` on 0.078 / 0.078 vs off 0.080 / 0.078 (differences 0-2%). Heavy pages are noisy between identical runs (`/load` 0.55-0.69, `/race` 0.76-1.02 s for BOTH flag values over 20-sample runs): on 0.55-0.68 / 0.76-0.89, off 0.58-0.69 / 0.83-1.02. A first run looked 10-20% slower on `/activities`; it was the per-connection `ObjectProvider` lookup in the router (now resolved once) plus run-to-run noise. `allow_jdbc_metadata_access=false` alone changes nothing (checked with the flag off) |
| 2026-11-19 | Phase 2, provisioned empty tenant `testtenant` (scratch, local Postgres), flag ON | 20 schema statements, 18 tables; tenant `/activities` 0 rows, pages `/ /load /race /recovery /performance` 200; owner `/activities` still 606 rows; second boot `Schema update 'testtenant': 0 statement(s)`; both warm-ups logged `starting for 2 tenants`; scratch DBs `running_u_testtenant` and `running_control` dropped afterwards (not the owner's DB) |
| 2026-11-19 | Phase 3, same jar and restored copy `running_restore_test`, 6 pages, flag ON (with secret key) vs OFF, one cold request each | all 200 and same order of magnitude (`/` 2.1 vs 2.3 s, `/activities` 0.75 vs 0.58, `/load` 6.0 vs 7.1, `/race` 1.7 vs 1.3 s; cold, warm-ups running, not a timing gate). `/garmin/status` state `OK` with the env key under the flag ON (owner key still used). Flag ON without `APP_TENANT_SECRET_KEY`: refuses to start with a clear message, no secret printed. Start-up 8.5 s both. `Schema update 'wout': 0 statement(s)` |
| 2026-11-19 | `deploy/backup.sh` run; `running.dump` of it restored into a scratch DB | counts identical to live; scratch DB dropped |
| 2026-11-19 | Phase 4 backup before shipping the new entities: `deploy/backups/all-20261119-1442/` (`running.dump` 48 MB, `running_p3.dump` 35 MB), `running.dump` restored into scratch `running_restore_p4` | all 22 table counts identical (md5 of the count list equal), activities 606 |
| 2026-11-19 | Phase 4, flag OFF, same jar, restored copy: schema | Spring Boot's own update added `app_settings` and `activities.source` (nullable, 0 rows with a value, 606 rows untouched); `/register /setup /settings /backfill` answer 404 for the owner, anonymous `/register` 302 to login (as any unknown path), no "Nieuw account" link |
| 2026-11-19 | Phase 4, flag ON on a second restored copy that had neither addition | `Schema update 'wout': 2 statement(s)` = `alter table if exists activities add column source varchar(16)` + `create table app_settings (...)`; second boot on the first copy: 0 statements |
| 2026-11-19 | Phase 4 cold single requests (owner session, same jar, same copy), flag OFF vs ON | `/` 4.32 vs 4.04 s, `/activities` 0.54 vs 0.49, `/load` 10.61 vs 10.96, `/race` 1.99 vs 1.99 s (cold, not a timing gate; same order, no extra SQL on the owner path: `OwnerModeTest` asserts zero settings reads for the owner) |
| 2026-11-19 | Phase 5, flag OFF, new jar, restored copy `running_restore_test`, one request each | `/` 0.69, `/activities` 0.52, `/load` 1.19, `/race` 1.74, `/recovery` 0.70, `/performance` 0.53 s (cold, all 200); `/coach /pbs /ai /activity/{id}` 200; owner activity page still has the Strava link and Prestatie-analyse button; no `capabilityNote`/panel; grep for the temporary password and remember-me key in the log = 0 |
| 2026-11-19 | Phase 6 backup-all, local `running-db`, flag-on app on restored copy had created `running_control` + tenant `running_u_zz_admin1` | `deploy/backups/all-20261119-1542/`: `running` 49,352,978 B (85 TOC entries, same as the Phase 0 dump), `running_control` 7,879 B, `running_p3` 36,297,694 B, `running_u_zz_admin1` 30,333 B + manifest; the tenant dump restored into scratch `running_restore_p6`: 19 tables = live 19; control row count query "2 actief van 2". `*_restore_test` is excluded by the script (the restored copy used as owner DB in this test is therefore not in the dump) |
| 2026-11-19 | Phase 6 flag OFF, new jar, restored copy, one request each | `/` 0.67, `/activities` 0.62, `/load` 1.23, `/race` 1.54, `/recovery` 0.46, `/performance` 0.37 s (cold, all 200; same order as Phase 5); `/admin/users` and `/register` 404; no "Gebruikers"/"Instellingen" link; no `running_control` created; 0 log lines mentioning multi-user/control; password not in log |
| 2026-11-19 | Phase 7 final comparison: `app.jar` built from this tree, restored copy `running_restore_test`, owner session, 15 warm requests per page after 20 s, median, two runs each flag off / on | off: `/` 0.113 / 0.135, `/activities` 0.239 / 0.251, `/load` 0.746 / 0.763, `/race` 0.861 / 0.937 s; on: `/` 0.106 / 0.111, `/activities` 0.244 / 0.236, `/load` 0.763 / 0.777, `/race` 0.889 / 1.000 s. Phase 0 baseline (Docker, 2 GB): 0.117 / 0.096 / 0.745 / 1.018 s. Flag on vs off equal within noise; `/load` and `/race` match Phase 0 (`/activities` is slower here than Phase 0, same for both flags: different runtime, not the feature). Password grep in both logs = 0; scratch `running_control` dropped, `running-db` stopped; port 8097 used because 8099 was occupied by another Java process of the owner |
| 2026-11-19 | Phase 4 manual flag-on run | wrong invite code 403; signup 302 to `/setup`, own DB `running_u_p4user` created; `/` and `/activities` redirect to `/setup` until onboarded; fake Garmin key against the real Garmin server: "Garmin weigert deze sleutel", nothing stored; audit rows `SIGNUP_BAD_CODE`, `PROVISION_STARTED`, `PROVISIONED`, `SIGNUP` with ip; greps for owner password, Strava secret, remember-me key, user password, invite code, fake key in 4 logs = 0. Scratch DBs `running_control`, `running_control_b`, `running_u_p4user`, `running_restore_p4`, `running_restore_p4b` dropped afterwards (all mine, never `running`) |

## Session log

Newest last. One entry per session: what was done, what was verified, what is next.

- **2026-11-17** — Analysis session. Read the whole `runner` module, the 18 entities, auth, Strava/Garmin
  adapters, schedulers, deploy compose and the in-memory caches. Found the singleton landmines (five caches keyed by
  activity id, one Garmin token cache, one sync "busy" flag, global `configured` check, one-shot warm-ups).
  Wrote `docs/multi-user-design.md`. No code changed.
- **2026-11-17** — Owner answered the four open points in session: O1 full guarded reset only, O2 Dutch only,
  O3 counts + last sync in `/admin/users`, O4 "key verlopen" banner with data kept. Recorded as D11–D14 in
  `docs/multi-user-design.md` §3 and in §19. Checklists updated. Still no code changed.
- **2026-11-17** — Review session. Checked the design against the code and the current Strava/Garmin terms; 15
  corrections, listed in design §20. Main ones: owner chose Hibernate update per DB instead of Flyway (D8); no
  custom `DataSource` bean; filter after `AuthorizationFilter` (remember-me); start-up without tenant (§5.7);
  `encoder.matches` for the owner password; OWNER fixed to `BOTH`; reset = archive by rename; phases reordered so
  per-tenant state exists before signup; Strava subscription + 10-athlete cap. Removed the stale
  `review-package.md`. Still no code changed.

- **2026-11-19** — Phase 0. Baseline tests green on Java 23 before starting. Used the local deploy stack
  (`running-db`, was stopped, started and stopped again; the owner's `running` DB only read via `pg_dump`/`SELECT`).
  Fresh dump, restore into `running_restore_test`, booted the current image against it (own container on port 8099,
  no Strava/Garmin credentials, removed afterwards), row counts match, schema-only dump saved in
  `docs/multi-user-baseline/running-schema.sql`, timings in the Measurements log. Added `deploy/backup.sh`
  (tested: dumps `running` and `running_p3`, manifest with counts, restore verified) and `deploy/backup.ps1`
  (**not run**, no Windows here; same logic, please run once on the server). Findings: the DB has 22 tables, 4 of
  them legacy upper-case ones no entity maps (design corrected); there is an extra DB `running_p3` (35 MB, copy of
  an earlier experiment; the backup-all picks it up as `running_*`); `running_restore_test` is left in the local
  volume (scratch, owner may drop it). `deploy/backups/` and `running.dump` are git-ignored. Not done on purpose:
  wiring `backup.sh` into the systemd timer (Phase 6 checklist; changes the owner's nightly job). No questions asked.

- **2026-11-19** — Phase 1 (owner: Phase 0 APPROVED, Linux deploy only). Plan: `MultiUserProperties`, `ControlDb`,
  control schema, principal/user-details, `OwnerBootstrap`, conditional `SecurityConfig`; files in `runner/.../tenant/`
  (`MultiUserConfig.kt` holds all flag-on beans and `MultiUserGuards`). Tests (H2 in PostgreSQL mode, no new
  dependency): `OwnerBootstrapTest` (create, same hash on unchanged password, re-hash on change, blank keeps hash,
  changed username/2nd owner/other owner DB refused, case-insensitive lookup, disabled user, guards for blank password
  and H2 URL, URL helper) and `FlagOffContextTest` (no `ControlDb`/`MultiUserProperties`/`ownerBootstrap` bean,
  `InMemoryUserDetailsManager`, owner pool `maximumPoolSize == 2`). Full suite on Java 23: core 434, runner 186, 0
  failures. Manual, flag ON against `running_restore_test` (local `running-db`, reached via container IP, port not
  published; jar run with Strava/Garmin env blanked, throwaway passwords): `running_control` auto-created, OWNER row
  `wout`/`running_restore_test`; login 302 to `/`, wrong password to `/login?error`, `/activities` `/load` `/race`
  200; restart with same password: hash md5 unchanged and the remember-me cookie alone still gives 200 on `/`; changed
  password: hash changed, new password works, old fails; blank `APP_PASSWORD` refuses to start with the clear message;
  no password/remember-me key in any of the 4 logs (grep 0). Flag OFF against the same copy: login, `/`
  `/activities` `/load` `/race` 200, no `running_control` database created, no "control" in the log. The owner's DB
  `running` was never connected to. Decisions/deviations: owner tenant id = lowercased `APP_USERNAME`, which must match
  `^[a-z][a-z0-9_]{2,30}$` when the flag is on (start-up refuses otherwise); `last_login_at` is written by
  `LastLoginRecorder` on form login only (remember-me re-auth does not write); `auth_audit` gets
  `OWNER_CREATED`/`OWNER_PASSWORD_UPDATED` rows; one-owner rule is enforced in code, not by a partial index (H2).
  Left over: I dropped the scratch `running_control` I created in the local Postgres after the flag-on run (it is not
  the owner's DB); `running-db` was started for the test and stopped again; no timings compared (Phase 2 gate).
  Phase 1 does not change `ddl-auto` or add a `DataSource`. Owner answers (2026-11-19): Phase 1 approved; APP_USERNAME fits the regex; Testcontainers approved for Phase 2; commit requested. No backup needed: nothing ran against
  the owner's database `running`.

- **2026-11-19** — Phase 2. Baseline suite green before starting. Built, in `runner/.../tenant/`: `TenantContext`/`TenantKey`,
  `TenantRegistry`, `TenantRoutingDataSource` (wraps the auto-configured owner pool through a static `BeanPostProcessor`, tenant
  pools 2/0/idle 2 min, fail closed), `TenantContextFilter` (after `AuthorizationFilter`, registration disabled so it is not added
  twice), `TenantSchemaUpdater` (+ guard, + unique-constraint churn filter, runs owner first in a `SmartInitializingSingleton`,
  owner refusal stops start-up, a broken tenant is skipped), `TenantJobRunner` (strava sync, garmin sync, race log, load/race
  warm-ups; flag off = job runs once like before), `TenantProvisioner` + `--provision-user=` CLI, `MultiUserEnvironmentPostProcessor`.
  Tests: 8 new classes (unit: context, routing, registry/jobs, schema guard, owner assertion + provisioner validation, Garmin gate;
  Testcontainers: `MultiUserBootIT`, `IsolationIT` with login, remember-me-only cookie, disabled tenant, same activity id in two
  tenants). Suite on Java 23: core 434, runner 220, 0 failures. Findings that changed the design (design updated, §5.5, §5.7,
  §8.2, Phase 2 text): (1) Hibernate 6.6 has no `SchemaUpdate` in core, the migrator SPI is used; (2) Hibernate re-creates every
  unique constraint on every run (also today's `ddl-auto: update`), so a literal "zero statements" needed
  `UniqueConstraintChurn`; `SKIP` loses constraints on new tables; (3) `spring.config.activate.on-property` checks presence, not
  value, and would have set `ddl-auto: none` with the flag OFF: replaced by an `EnvironmentPostProcessor` (37 tests caught the first
  attempt); (4) provisioning never drops on failure (hard rule 1 over the old §5.5 cleanup); (5) two Phase 3 items pulled forward so
  the Phase 2 acceptance is true: `TenantKey` cache keys and an interim OWNER-only guard on the Garmin coordinator. Flag-off check:
  `FlagOffContextTest` (no multi-user bean, `ddl-auto` still `update`, owner pool size 2) + manual run of the same jar with the flag
  off against the restored copy: login, `/ /activities /load /race` 200, no control DB created, no multi-user log lines. Manual,
  flag ON: see Measurements log. Never connected to the owner's database `running`: no backup needed (nothing ran against it); all
  runs used `running_restore_test` in the local container (stopped again). No secret in any log (grep 0). Open / left for later:
  `tenant-pause` default is still `0s` (Phase 3); `OwnerBootstrap`'s `InitializingBean` was replaced by an `initMethod` bean so the
  registry really starts after it (ordering bug found by the first IT run); `TenantContextFilter` answers 403 for a disabled tenant
  but does not end the session (Phase 7). Questions asked: none. Owner approved Phase 2 and asked for a commit (2026-11-19).

- **2026-11-19** — Phase 3. Baseline suite green. Built: `SecretCipher` (AES-256-GCM, `enc:v1:`, null on bad/foreign value),
  `CredentialResolver` + `TenantSettings` port, per-tenant `GarminTokenProvider` (state per tenant, key rotation drops the token,
  `evict`, `secrets()` = every known key/token + the env key, so redaction also holds for non-owner tenants), per-tenant
  `GarminSyncCoordinator` flags (the single executor still serialises tenants on purpose) with the "usable key" check coming from the
  resolver, `GarminSyncView`/`GarminSyncController` through the resolver, `GarminKeyBanner` (non-owner tenants with a stored AUTH
  error only; false without a DB read for the owner/flag off), `evict(tenant)` on the four caches, `StravaRateBudget` (read headers,
  70% of the 15-min or daily budget, 429 block, stale windows ignored) + `BackfillGate`, `app.multi-user.tenant-pause` now `5s`,
  `app.multi-user.secret-key` (`APP_TENANT_SECRET_KEY`) required when the flag is on. Decisions/deviations (design updated):
  (1) the OWNER's Garmin key is only the env key, never read from his DB (design said "setting, else env"; the owner has no
  `app_settings` table before Phase 4 and invariant 5 forbids the extra query); (2) no `TenantSettings` store yet: tenants have no key
  until Phase 4, so they get `NOT_CONFIGURED` and zero Garmin calls (tested); (3) `StravaApiClientImpl` GET calls now use `toEntity`
  to read headers: same requests, same bodies (the only change on the owner's Strava path; `StravaExternalIdTest` and the suite pass);
  (4) the banner has no link, `/settings` does not exist before Phase 4. Not built, belongs later: per-tenant backfill queue that uses
  the budget/gate and the progress page (Phase 4), `/settings`. Verified: core 434 + runner 241 tests, 0 failures; manual
  runs flag off and on against `running_restore_test` (see Measurements log), grep for the fake key/password/remember-me key/master
  key in both logs = 0. Never connected to the owner's `running`: no backup needed. I created and dropped the scratch DB
  `running_control` in the local container; `running-db` stopped again. No questions asked.

- **2026-11-19** — Phase 4 (owner: Phase 3 approved, Strava subscription + 10 athletes done, `APP_SIGNUP_CODE`/`APP_TENANT_SECRET_KEY` in `deploy/.env`). Baseline 434 + 241 green. Plan: persistence (`app_settings`, `activities.source`), modes, signup, wizard, OAuth state, settings/reset, paced backfill, tests, manual runs. Built (all behind the flag except the two additive columns/tables): `settings/db/AppSettingEntity` + `AppSettings`/`SettingsStore`; `DataMode`, `TenantModes`, `DataModeGuard`; `InviteCodes`, `AttemptLimiter`, `ClientIp`, `OAuthState`; `TenantReset` + `DatabaseMaintenance`; `TenantBackfill` + `BudgetGatedStravaClient`; web layer in `tenant/web/`; templates `register`, `setup`, `settings`, `backfill`, `conflict` (+ small CSS, login link, footer link, banner link); `GarminTokenProvider.verify(key)` (token exchange only, nothing cached); `TenantProvisioner.provision(name, password)`; `AppUserRepository.audit(..., ip)`; `MultiUserProperties.toString` no longer prints the master key/invite code. Decisions/deviations (design updated): (1) mode fixed once onboarded, other source always 409 (stricter than "once data exists"); (2) Strava re-link as another athlete is refused when data exists; (3) `StravaOAuthController` is conditional on flag off and `TenantStravaOAuthController` replaces it with the flag on, so the owner's flag-off flow is byte-for-byte as before; (4) `OnboardingGate` is an MVC interceptor and uses the request URI, because `servletPath` is empty in MockMvc (first IT run caught it); (5) the nightly Strava job does not plain-sync a tenant whose first fetch is pending, it queues the paced backfill; (6) scheduler skips UNSET/GARMIN tenants. `IsolationIT` now onboards `anna` first (she would otherwise be redirected to `/setup`). Verified: 434 core + 275 runner tests, 0 failures (new: `InviteCodeTest` 6, `OAuthStateTest` 5, `DataModeTest` 6, `OwnerModeTest` 3, `OwnerSafetyTest` 3, `StravaSchedulerGuardTest` 1, `OnboardingIT` 8, 2 more in `FlagOffContextTest`); backup + restore drill, flag off/on manual runs and screenshots of register/setup/settings/backfill: see Measurements log. Never connected to the owner's `running`: only `pg_dump`/`SELECT` through `backup.sh`. Not done (cannot be from here): real Strava OAuth round trip and the forwarded-IP check behind Funnel; both are owner steps under "Next session starts here". Not built, belongs later: single-use invite codes and `/admin/users` (Phase 6), compose passing the new env vars (Phase 6), throwing-stub tests per mode and guards on the manual Strava routes (Phase 5), session invalidation on disable (Phase 7). `running-db` was started for the drill and stopped again. No questions asked.

- **2026-11-19** — Phase 5 (owner: Phase 4 approved). Baseline suite green (434 + 275). Plan: projector + collision guard, mode guard in Strava paths, throwing-stub tests, capability matrix/panel, AI context, docs. Built: see "Phase 5 facts" above. Question asked and answered: `/ai` for non-owner tenants with Strava data (R14) → owner: leave for everybody; recorded in design §19b. Findings: the Strava guard belongs in the client (one place, also covers the nightly job and the backfill); dashboard and `/coach` read `strava_tokens` and offered "Koppel Strava" to a GARMIN tenant (fixed); a trailing lambda on `GarminSyncCoordinator` silently became `afterRun` (2 tests failed, constructor order fixed). Verified: 438 core + 283 runner tests, 0 failures (new: `GarminActivityProjectionTest` 4, `GarminProjectorTest` 1, `ModeGuardedClientTest` 3, `ModeIsolationIT` 4); flag-off manual run (Measurements log). Never touched the owner's `running` DB (restored copy `running_restore_test` only; `running-db` started and stopped again); no secret in logs. Not done: real Garmin key run, browser session on a GARMIN tenant (see Phase 5 facts), flag-on timing comparison (no owner-path change besides `TenantCapabilities` returning BOTH without a query).

- **2026-11-19** — Phase 6 (owner: Phase 5 approved). Baseline suite green (438 + 283). Plan: `/admin/users` + invites, compose env, backup-all in the nightly unit, status, docs. Built: see "Phase 6 facts" above. Decisions: (1) `APP_SIGNUP_CODE` remains the switch for `/register` and a master code; single-use codes are what the owner hands out (design §6.4/§14 updated); (2) disable is reversible (`enable` added), revoke of an invite = expire now, so no row is ever deleted; (3) the nightly unit keeps `migrate.sh backup` and adds `backup.sh` after it (additive: the old `running-*.dump` files still appear). Finding that mattered: the open-in-view EntityManager keeps the first tenant's connection for the rest of the request, so the first version of the admin list showed the owner's activity count for every tenant (caught by `AdminUsersIT`); fixed by a fresh thread per tenant read, recorded in design §19c. Verified: 438 core + 289 runner tests, 0 failures (new `AdminUsersIT` 6: owner-only incl. anonymous/tenant 403, counts without content, disable keeps the DB and stops an open session, enable, owner/unknown refused, single-use works once and is never shown again, invalid signup does not burn the code, revoked code dead, wrong/short code refused; `FlagOffContextTest` extended). Manual: flag-on jar on restored copy, browser look at `/admin/users` (owner 606 activities, new user 0; disable button, flash message), flag-off jar run (Measurements log). Scratch DBs I created in the local container (`running_control`, `running_u_zz_admin1`, `running_restore_p6`) dropped afterwards; `running_restore_test` (restored copy, scratch) now also carries the flag-on `app_settings` additions; the owner's `running` DB was only read by `pg_dump` (backup.sh). `running-db` started and stopped again. No secret printed or logged (throwaway passwords/keys only, grep 0). Not done / open: `status.sh` was not run as a whole and `status.ps1`/`backup.ps1`/Windows task were not run; the owner has to re-run `bash deploy/install-systemd.sh` for the nightly all-databases backup; `/admin/users` screenshot was checked on desktop width only. Questions asked: none. Owner then asked to verify the Linux `deploy/start.sh` route: `start.sh` runs `docker compose -f deploy/docker-compose.yml up -d [--build]`, compose reads `deploy/.env` next to it, `docker compose config` shows the four multi-user vars arriving (flag `false`, code and key `<set>`). After a code change use `bash deploy/start.sh --build`. Owner approved Phase 6 and asked for a commit.

- **2026-11-19** — Phase 7 (owner thought Phase 6 APPROVED: yes). Baseline 438 + 289 green. Built session invalidation, delete-user, redaction audit (see "Next action"). Tests: `AdminUsersIT` +2 (session ends and cookie cleared; delete: revoke failure aborts, typed name required, archive by rename, row DELETED, login dead, owner 403): 438 core + 291 runner, 0 failures. Not done on purpose: removing the flag-off path (needs owner sign-off, hard rule 6), perf comparison, any run against the owner's DB (none touched). No questions asked at first; later the owner asked what removing the flag means: advised to keep it, owner agreed by asking for a commit once nothing blocks. Perf comparison done (Measurements log).

- **2026-11-19** — Code review of phases 0-7 (owner asked for a review, then "fix what matters"). Fixed: (1) login/signup
  rate limit bypass: with `forward-headers-strategy: framework` the wrapped request's `remoteAddr` is the client-chosen first
  `X-Forwarded-For` entry; reproduced (12 tries with rotating fake entries, never locked), `ClientIp` now unwraps to the
  container request (design §6.4 corrected; prod config unchanged); (2) delete-user confirmation was pre-filled by a hidden
  field: now a typed name in a disclosure with a danger button; (3) `enable` runs the schema updater for that tenant (it was
  skipped at boot while disabled), failure rolls back and shows a flash; (4) a disabled user's open session is sent to
  `/login?disabled` with a message instead of a bare 403 (tests updated); (5) stale "sessie loopt door" text on `/admin/users`;
  (6) UI: pages marked NOT_AVAILABLE are hidden from the menu (`tenantCaps.available`), Instellingen/Gebruikers moved from the
  footer to the main nav, footer names only the tenant's sources, danger style for reset/delete, Garmin help on `/settings`,
  copy button for a new invite code; (7) too-long password got the "minstens 10 tekens" message. Flag off: nav, footer and
  pages unchanged (`tenantCaps` answers BOTH without a query; manual jar run, `/settings` and `/admin/users` 404). Verified: core + runner suite green (runner 292 tests, 0 failures; `AdminUsersIT` now reads the invite code from `#newCode`);
  flag-on jar on a throwaway Postgres container, screenshots of admin/settings/nav/kicked-out login. Left on purpose: single
  scheduler thread for per-tenant jobs (owner runs first; changing the pool alters the owner's job concurrency), Garmin
  projection efficiency, invite page refresh re-POST.

## Guardrail checklist before any commit

- [ ] No secret in a log line, template or exception message
- [ ] No route that can touch the owner tenant while the caller is another tenant
- [ ] No `DROP`/`TRUNCATE`/`DELETE`/`RENAME DATABASE` without a tenant guard (`running_u_` prefix, never the owner DB)
- [ ] No new `DataSource` bean, no Flyway, no `ddl-auto` change on the flag-off path
- [ ] Existing owner pages unchanged (numbers and timings)
- [ ] `docs/multi-user-design.md` updated if a decision changed, and the decision logged above
