# Change playbooks and pitfalls

Use this when you know *what* to change. Pick the matching recipe, read the named context docs, then open only the
files you need (find them with `rg` or `docs/context/file-index.md`). After the change, follow "Finish checklist".

## Tooling quick reference

```bash
# Tests (MUST use Java 23; Java 21 gives misleading "Inconsistent JVM target")
JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:test
JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test --tests 'com.running.coach.DailyAdviceTest'
JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :runner:compileKotlin

# Run the app locally (H2 dev profile; Postgres with docker compose up -d and no profile)
./gradlew :runner:bootRun -Dspring.profiles.active=dev
# PostgreSQL: docker compose up -d && ./gradlew :runner:bootRun
# NEVER: docker compose down -v  (deletes shared running_pgdata volume, incl. prod on server)

# Context index
python3 tools/context/build_context.py         # regenerate docs/context/file-index.md
python3 tools/context/build_context.py --check # fails if stale
```

There is no configured linter/ktlint in the modules. Follow existing Kotlin style, small functions, same package
conventions, and comment only where non-obvious. `core/` has **no Spring** (only Jackson annotations allowed).

## Playbook A — Change or add a calculation / rule / threshold

1. Read `docs/context/calculations.md` (and `architecture.md` for wiring).
2. Find the owning `core` object (`rg "data class .*Config|object .*Algorithm|const val" core/src/main/kotlin`).
   Rules and thresholds belong **only** in `core`; a page or runner service must not duplicate a threshold.
3. Edit the owning `core` object (add a config field with a default when it should be adjustable). Keep it pure Kotlin,
   deterministic, and free of DB/Spring. Reuse shared definitions (`Evenness`, `HrZones.resolveMaxHr`,
   `HrvClassifier`, `ComparableRuns`/`RunComparison`, `HardSession`/`toSessionClass`, `Physiology`/`PhysiologyZones`,
   `Conclusions`/`Evidence`) instead of new copies.
4. If the rule changes persisted or cached output, bump its `VERSION` constant and make sure cache keys include the
   revision/version where relevant. Daily snapshots stay immutable; do not rewrite stored snapshots.
5. Add/extend unit tests in `core/src/test/kotlin/com/running/...` (boundaries, golden values like `GoldenLaps`,
   missing-data cases, `CentralDefinitionsTest` if a shared verdict is involved).
6. If the runner service needs a new input/output, update the service and its page builder, and its tests. Keep
   "measured / calculated / estimated / unknown" provenance honest; never invent missing values.
7. Update `docs/context/calculations.md` if a formula, threshold, version or page use changes.

Pitfalls: recomputing a verdict on a page; threshold drift between pages; changing defaults without checking the
owner's existing data; treating `null`/insufficient data as zero; mixing units (distance m, time s, speed m/s, pace
s/km, cadence Strava per-foot ×2 = spm, HR bpm, UTC start time with timezone string); forgetting a test for
insufficient data (should yield UNKNOWN / INSUFFICIENT, not a verdict).

## Playbook B — Add a new page (route + template)

1. Read `docs/context/pages-and-frontend.md`, `docs/ui-guidelines.md` (binding) and check a similar existing page
   (route → controller → service → page builder → template). Copy that pattern.
2. If new data/rules are needed, put logic in `core` first (Playbook A). Create/extend an analysis service in
   `runner/.../analysis/` that loads stored data and returns a report model. Cache per tenant/day/data revision with
   `TenantKey` and `DataRevision` (see `LoadService`/`PerformanceService`), never without tenant key.
3. Create a `*PageBuilder`/`*Text` object in `runner/.../analysis/` for Dutch text, labels, chart specs and view
   models (keeping templates simple). Put `title`/meta and other attributes on the model.
4. Add a thin controller in `runner/.../frontend/` (`@Controller`, `@GetMapping`, parse query params via existing
   `PeriodChoice`/window helpers, call service/builder, return template name). GET must stay read-only; any mutation
   is a `POST` with redirect + flash.
5. Create `runner/src/main/resources/templates/<name>.html` using `layout.html` (`<html th:replace="~{layout}">`,
   `<th:block th:fragment="content">`), `fragments.html` (`pageHead`, `conclusion`, `tile`, `limits`,
   `windowForm`, `emptyState`, `help`, ...), `app.css` tokens/classes. No inline CSS/JS blocks; charts with time
   axis use `RC.timeChart`.
6. Wire navigation: add `NavTab` (if main destination) and `PathRule` prefix rules in `frontend/Navigation.kt`
   (more specific prefixes first). Check `NavigationTest`.
7. Add `PageCapability` in `tenant/web/Capabilities.kt` `CapabilityMatrix` for STRAVA/GARMIN/BOTH (honest levels and
   notes; update `docs/multi-user-capabilities.md` and its tests if present).
8. Optional AI: add `PromptPage` entry (`analysis/PromptContext.kt`), a branch in `PagePromptService` reusing
   `AiAnalysisService` builders, pass the page key to `pageHead(..., promptPage, ...)`; test the prompt.
9. Add controller/page-builder tests in `runner/src/test/kotlin/com/running/...` (patterns: `*ControllerTest`,
   `*PageTest`). Run tests and **open the page in a browser** in light/dark at 1280 and 375 px.
10. Regenerate `docs/context/file-index.md` (`python3 tools/context/build_context.py --check`), and update
    `docs/context/pages-and-frontend.md` route table if you added a main route.

## Playbook C — Change an existing page / template / text

1. Read `docs/ui-guidelines.md` and `pages-and-frontend.md`; open the controller, page builder and template.
2. Prefer a page-builder/test change if only wording/formatting changes; use `Format`/`PerfDates` and the core enum
   labels. Dutch plain language, one name per thing; keep conclusion-first ordering and provenance badges.
3. Use existing fragments instead of new markup; keep light/dark and 1280/375 px working; keep period forms
   adjustable and URLs shareable. No inline CSS/`<style>`.
4. Preserve model attribute names/contracts between controller, builder and template; Thymeleaf errors appear at
   runtime, so start the app and click through the page (and its empty/error states) before reporting.
5. Run relevant controller/page tests; update tests when text/golden values change intentionally. Update context
   docs if behaviour/routes/names changed.

Pitfalls: template edits that reference missing model attributes; hardcoded links instead of `@nav`/routes;
copying thresholds into templates; relying on Thymeleaf number locale (fixed `en`); changing a page verdict without
changing the shared core definition; forgetting empty state or mobile layout.

## Playbook D — Fix a bug in analysis or a calculation

1. Locate the owning core code and read its existing tests first.
2. Add a failing test that reproduces the bug with minimal data (a golden test if lap classification is involved;
   check `GoldenLaps`/`TrainingAnalysisExtraTest` patterns). Prefer testing the core function directly.
3. Fix in the owning core object; if the bug is in assembly/caching in runner, fix there and add a service test.
4. Check whether stored/cached data is affected: bump `VERSION` if output semantics change, confirm `DataRevision`
   listener/cache invalidation works (e.g. `CacheInvalidationAfterSyncTest`, `RepositoryRevisionTest`). Do not mutate
   historical daily snapshots.
5. Run `:core:test :runner:test` and, for UI-visible changes, check the page in the browser.

## Playbook E — Add or change stored data (entity/table/column) or a repo port

1. Read `data-and-multi-user.md`. Schema is Hibernate `ddl-auto: update` (no Flyway — D8). **Additive and nullable
   only** for new columns; give defaults for existing rows; never rely on a destructive migration.
2. Domain model + repository interface (port) go in `core` (package of the domain, e.g. `coach/DailySnapshot.kt`,
   `plan/Plan.kt`). Entities, Spring Data JPA interfaces and `*RepositoryImpl` adapters go in `runner/.../*/db/`
   (implement the core port). Map entity ↔ domain explicitly; keep raw payloads out of domain.
3. If the write affects derived analyses, inject `DataRevision` (optional `= null` for tests) and call `bump()`
   after writes. Update any cache key if the new data influences cached results.
4. Multi-user: every tenant DB gets the same schema; `TenantSchemaUpdater` applies schema changes per tenant when the
   flag is on (Hibernate `ddl-auto` is forced to `none` there). Verify tests in `runner/src/test/.../tenant/` still
   pass (Switching the flag on/off must not break). Do not add a separate DataSource or touch JPA config without
   reading `docs/archive/multi-user-design.md` and `docs/multi-user-status.md`.
5. Add repository/adapter tests (in-memory fake or `*DbTest`), and controller/service tests for the feature. Update
   `data-and-multi-user.md` table/port list. Never run destructive compose commands; never drop tenant DBs.

Pitfalls: changing `ddl-auto`; adding Flyway; storing derived results that should be computed on demand; forgetting
`DataRevision.bump()`; caching without `TenantKey`; treating the owner DB as a tenant DB; secrets without
`SecretCipher`; touching `SecurityConfig` or scheduler beans without the multi-user design.

## Playbook F — Add or change Strava/Garmin sync, scheduler or external call

1. Read `architecture.md` (flows), `data-and-multi-user.md` (adapters/schedulers) and `docs/garmin-status.md` (Garmin
   state) or the Strava flow in code.
2. Keep pure mapping/use cases in `core` (`strava/spi`, `strava/usecase`, `garmin/spi`, `garmin/usecase`); HTTP/JSON
   and persistence in `runner` adapters (`*/adapter`, `*/db`).
3. Strava calls: go through `StravaSyncCoordinator` and `StravaRateBudget`; honour `BackfillGate` where relevant;
   honour `DataModeGuard`/`ModeGuardedStravaClient` (multi-user). Garmin calls: use `GarminApiClientImpl`,
   `GarminRetry`, `GarminRangeSync`, `GarminTokenProvider`, store provenance and (when enabled) raw payloads.
4. Store source/provenance honestly (null source = STRAVA legacy, GARMIN projection distinct; never overwrite a
   manual terrain confirmation). Bump `DataRevision` after successful writes.
5. Controllers for sync actions are `POST` (check `NoStateChangingGetTest`); UI progress/status polling is GET and
   read-only. Schedulers guard on configured tokens/keys and run through `runPerTenant` so multi-user handles each
   tenant sequentially (OWNER first, pause); startup uses `StartupJobs` delay/min-interval.
6. Tests: adapter mapping tests with fixtures, coordinator/rate-budget/retry tests, cache invalidation after sync,
   tenant routing/guard tests. Never call real Strava/Garmin in tests.

## Playbook G — AI prompt / in-app AI change

Read `docs/ai-integration.md` and `architecture.md` (Daily advice → prompts). `AiAnalysisService` builds formatted,
provenance-labelled prompt text; `PagePromptService` builds per-page contexts; `AiChatService`/`LangChain4jAiChat`
send only under guardrails (free-model allowlist, hourly session limit, one in-flight call, 60k char cap, 90 s
timeout, no retries). Prompts label measured/calculated/estimated/unknown and never decide training: the Daily
Advisor is the only authority. Keep keys server-side, never logged or rendered. Tests: `AiPromptTest`,
`AiRunComparisonPromptTest`, `PagePromptPainGuardrailTest`, `PagePromptZoneProvenanceTest`, `AiChatServiceTest`,
`FreeModelListTest`. Never add a provider SDK or a paid model fallback.

## Playbook H — Multi-user / tenant / security / capability change

1. **Read first:** `docs/multi-user-status.md`, `docs/archive/multi-user-design.md` (frozen reference, explicitly
   named here), and for page availability `docs/multi-user-capabilities.md`.
2. Keep the flag-off path intact: single-user app, `TenantContext.current()` null, `TenantCapabilities` BOTH,
   `InMemoryUserDetailsManager` when password is set, no multi-user beans.
3. Owner-safety rules are binding: never migrate/reuse the owner's `running` DB for a tenant, never drop a database,
   OWNER can never be disabled/deleted, delete = `oauth/deauthorize` + archive rename, `ddl-auto` must stay `none`
   when the flag is on, control DB separate (`running_control`), no Flyway.
4. Any new cache must use `TenantKey`; any cross-tenant read must use a fresh thread/datasource-aware code (open-in-view
   EntityManager pins the first tenant connection; see `AdminUsers`). Any new background job must run via
   `runPerTenant`. Any new page needs a `CapabilityMatrix` entry and navigation respects `caps.available`.
5. Add/extend tests in `runner/src/test/kotlin/com/running/tenant/` (unit + ITs: `IsolationIT`, `ModeIsolationIT`,
   `MultiUserBootIT`, `OwnerSafetyTest`, `FlagOffContextTest`, ...) and run the full runner test suite.

## Finish checklist

- [ ] Logic/thresholds live in `core` with unit tests; runner only assembles/formats.
- [ ] `JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:test` passes.
- [ ] UI changes: verified in browser, light + dark, 1280 + 375 px, no console errors; empty/error states okay.
- [ ] Writes bump `DataRevision`; caches keyed by tenant/day/revision; GET endpoints remain read-only.
- [ ] Provenance and missing-data behaviour stay honest (no invented values, no medical claims).
- [ ] Multi-user flag-on compatibility considered when touching DB, caches, schedulers, security or pages.
- [ ] `python3 tools/context/build_context.py --check` passes; curated context docs updated when routes, formulas,
      versions, packages or architecture changed.
- [ ] `docs/README.md` / relevant active docs updated only when truly needed; do not edit `docs/archive/`.
