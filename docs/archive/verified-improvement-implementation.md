# Verified improvements IMP-01 to IMP-06: implementation report

> **Archived 2026-12-23.** Completed implementation report for the verified improvements of 22 December 2026
> ([`verified-improvement-audit.md`](verified-improvement-audit.md)). Read this file only for what that pass changed,
> measured and tested. Current open work lives only in [`docs/improvement-plan.md`](../improvement-plan.md).

Date: 22 December 2026
Specification: [`verified-improvement-audit.md`](verified-improvement-audit.md)
Baseline: commit `697b56f` (working tree changes are not committed)

## Executive summary

All six verified improvements from the audit are implemented:

- **IMP-01:** every analysis cache now includes a per-tenant data revision in its key, and writes bump that revision
  and evict the superseded entries for that tenant. A Strava edit/crop is visible on the next request without a
  restart; another tenant's cache is untouched.
- **IMP-02:** the dashboard computes one `PerformanceReport` and one `DailyBasis` and passes them through. The
  aggregate results (`PerformanceService.report()`, `LoadService.base()` and `RaceService.overview()`) are cached
  per tenant, day, parameters and data revision.
- **IMP-03:** the what-if distance field on Week has a visible `Afstand (km)` label associated with the input.
- **IMP-04:** `.help > summary` uses `--fs-2xs` (12 px) and the phone override that pushed `.dash-day-today` to 10 px
  is removed.
- **IMP-05:** on phones the profile links, theme buttons, calculation-settings summaries and date-pick button are
  at least 44 px high.
- **IMP-06:** `garmin.backfill.pause=0s` is set only in the `MultiUserIT` test properties; the production setting
  remains `2s` in `application.yml`.

Final result of `JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:test`:
**BUILD SUCCESSFUL in 3m 9s**, **844 core tests + 545 runner tests, 0 failures, 0 errors, 0 skipped**.

Warm-request medians on an isolated instance against the same restored copy of the production data (631 activities)
improved on every measured path: `/` 2034 → 674 ms (-67 %), `/performance` 2584 → 1263 ms (-51 %), `/race`
1775 → 86 ms (-95 %), `/race/history` 2722 → 1848 ms (-32 %), `/load` 1531 → 528 ms (-66 %).

## Status of the six items

| Item | Status | What was verified |
|---|---|---|
| IMP-01 | Done | `DataRevision` in every derived cache key; real activity/Garmin/settings/goal writes bump it; listener eviction; tenant isolation tests pass; the new invalidation tests fail on the pre-change code. |
| IMP-02 | Done | Dashboard calls `performanceService.report()` and `dailyRecommendationService.basis()` once each; report, load base and race overview are revision-keyed aggregate caches; warm requests reuse them; HTML output for the same data is unchanged. |
| IMP-03 | Done | All six rendered what-if forms on `/week` have a visible wrapping label `Afstand (km)`; form fields and posting names unchanged; no phone overflow. |
| IMP-04 | Done | Computed font sizes at 375/390 px in light and dark: `.help > summary` 12 px (text centred in the 19 px circle), `.dash-day-today` 12 px; 7-day strip keeps 7 columns. |
| IMP-05 | Done | At 375/390 px in light and dark: profile links, theme buttons, `details.calc-settings > summary` and `.date-field .date-pick` all measure 44 px; profile panel fits the viewport; desktop heights unchanged. |
| IMP-06 | Done | Test property only; production `garmin.backfill.pause: 2s` unchanged; full suite finishes in about 3 minutes instead of stalling past 600 s in `ModeIsolationIT`. |

## Files changed

Backend source:

- `runner/src/main/kotlin/com/running/analysis/DataRevision.kt` (new)
- `runner/src/main/kotlin/com/running/analysis/BestEffortService.kt`
- `runner/src/main/kotlin/com/running/analysis/DailyRecommendationService.kt`
- `runner/src/main/kotlin/com/running/analysis/ElevationAssessments.kt`
- `runner/src/main/kotlin/com/running/analysis/LoadService.kt`
- `runner/src/main/kotlin/com/running/analysis/PerformanceService.kt`
- `runner/src/main/kotlin/com/running/analysis/PhysiologyOverrides.kt`
- `runner/src/main/kotlin/com/running/analysis/RaceService.kt`
- `runner/src/main/kotlin/com/running/analysis/TerrainSettings.kt`
- `runner/src/main/kotlin/com/running/frontend/FrontendController.kt`
- `runner/src/main/kotlin/com/running/garmin/db/GarminRepositoryImpl.kt`
- `runner/src/main/kotlin/com/running/race/db/RaceGoalEntity.kt`
- `runner/src/main/kotlin/com/running/strava/db/ActivityRepositoryImpl.kt`

Frontend:

- `runner/src/main/resources/static/css/app.css`
- `runner/src/main/resources/templates/week.html`

Tests:

- `runner/src/test/kotlin/com/running/analysis/AggregateCacheTest.kt` (new, 5 tests)
- `runner/src/test/kotlin/com/running/analysis/CacheInvalidationAfterSyncTest.kt` (new, 2 tests)
- `runner/src/test/kotlin/com/running/strava/RepositoryRevisionTest.kt` (new, 2 tests)
- `runner/src/test/kotlin/com/running/garmin/GarminRepositoryImplTest.kt` (one new revision test)
- `runner/src/test/kotlin/com/running/tenant/MultiUserIT.kt` (test property `garmin.backfill.pause=0s`)

Documentation:

- `docs/verified-improvement-implementation.md` (this report)
- `docs/README.md` (index row for this report)

Pre-existing working-tree changes in `docs/img.png`, `docs/img_1.png` and `docs/improvement_prompt.md` were left
untouched. `docs/verified-improvement-audit.md` is the input specification.

## Technical explanation

### IMP-01: per-tenant data revision and cache invalidation

`DataRevision` is a Spring component with a `ConcurrentHashMap<TenantKey<Unit>, AtomicLong>`. `current()` reads the
revision of the current thread's tenant; `bump()` increments that tenant's revision, evicts the static
`PersonalBaselines` entry for the tenant and calls the registered cache-eviction listeners with the tenant id.
`TenantKey` keeps the owner (`null`) and named tenants apart, so a write in tenant A never changes tenant B's
revision or clears tenant B's entries.

Write paths that bump the revision:

- `ActivityRepositoryImpl`: `save`, `saveAll` (when non-empty), `updateTerrain`, `saveStreams`, `saveLaps`,
  `markDetailFetched`.
- `GarminRepositoryImpl`: all Garmin row upserts/replacements, when at least one record is written.
- `PhysiologyOverrides`: manual override save, reset and zone-method save.
- `TerrainSettings`: terrain-aware toggle and per-activity ignore toggle.
- `RaceGoalRepositoryImpl`: goal save, update and delete.

Derived caches include the current revision:

- `BestEffortService.streamCache`: `(activityId, revision)`.
- `ElevationAssessments.cache`: key triple includes the revision.
- `PerformanceService`: per-run analysis key and report key include the revision.
- `LoadService`: per-activity heavy key and aggregate base key include the revision.
- `RaceService`: per-race halves key and overview key include the revision.

`BestEffortService`, `ElevationAssessments`, `PerformanceService`, `LoadService` and `RaceService` register a listener
with `DataRevision` that calls their `evict(tenant)` so old keys do not accumulate. The existing `TenantEviction`
bean still calls the same `evict(id)` methods during tenant reset/delete; those methods now clear the aggregate maps
as well. Because `PerformanceService.report()`, `LoadService.base()` and `RaceService.overview()` bypass caching when
no `DataRevision` is injected (unit tests constructing services directly), existing test semantics are preserved.

### IMP-02: one analysis per request and revision-keyed aggregate caches

Step 1, request-level deduplication on the dashboard (`FrontendController.dashboard()`):

1. `performanceService.report()` is computed once.
2. `loadService.snapshot(perf = performance)` passes that report to `base()` / `performancePoints()`.
3. `dailyRecommendationService.basis(snapshot, performance)` passes it to `raceService.advice(performance)`.
4. `dailyRecommendationService.advice(basis)` uses the assembled basis.
5. `weeklyPlanningService.plan(snapshot, basis, ...)` uses the overload that already accepts a basis, so the weekly
   planner does not call `basis()` again.

Step 2, aggregate caches (all include the current tenant through `TenantKey` and the data revision):

- `PerformanceService.report()`: key `(today, zonePref, PerformanceWindows, revision)`.
- `LoadService.base()`: key `(today, revision)`; windows stay applied after the base in `overview()`/`response()`.
- `RaceService.overview()`: key `(today, RaceWindows, focusGoalId, revision)`.

Each cache is cleared in the service's `evict(tenant)`, which is called both by the `DataRevision` listener and by the
existing `TenantEviction` path. The cached objects keep the previous report/snapshot values for the same revision;
the tests assert object identity and that the repository is not read again for a warm call.

### IMP-03: visible what-if distance label

`week.html` wraps the `name="km"` input in `<label class="whatif-km-field" for="whatif-km-<date>">` with a visible
`<span class="field-label">Afstand (km)</span>` and adds the matching `id` on the input. The select keeps its existing
label. The form still posts the same field names: `week`, `days`, `mode`, `date`, `kind`, `km`. The small CSS rule
keeps the label above the 6 rem input beside the `Bekijk` button; on phones the row stays within the card.

### IMP-04: 12 px phone meta text

- `.help > summary` now uses `font: 700 var(--fs-2xs)/1 var(--font-body)` (12 px) instead of 11 px.
- In the `@media (max-width: 640px)` block, the `.dash-day-today { font-size: 0.625rem; }` override is removed, so it
  inherits the 12 px meta size. Letter spacing is unchanged, and the 7-column strip still fits.

### IMP-05: 44 px phone tap targets

Added inside the existing `@media (max-width: 640px)` block:

- `.date-field .date-pick { top: 0; bottom: 0; width: 44px; min-height: 44px; }`
- `.profile-panel a { display: flex; align-items: center; min-height: 44px; }`
- `.theme-choice button { min-height: 44px; }`
- `details.calc-settings > summary { min-height: 44px; }`

These rules are scoped to phones; desktop measurements are unchanged.

### IMP-06: test-only backfill pause

`MultiUserIT`'s `@SpringBootTest(properties = [...])` adds `garmin.backfill.pause=0s` with a comment. Production
`runner/src/main/resources/application.yml` still contains:

```yaml
garmin:
  backfill:
    default-days: 730
    chunk-days: 7
    pause: 2s
```

The startup sync is unchanged.

## Tests and results

New/updated regression tests:

- `CacheInvalidationAfterSyncTest` (2 tests): runs the real `SyncStravaDataImpl` against an in-memory repository that
  bumps `DataRevision`, then asserts that load, performance, best efforts and race halves reflect the edited/cropped
  activity with the same service instances and without restart. The second test verifies a write in one tenant never
  invalidates or leaks another tenant's cached result.
- `AggregateCacheTest` (5 tests): warm report/load base/race overview reuse cached objects without touching the
  repository; zone preference and performance windows get distinct entries; a write invalidates and recomputes from
  stored data; tenant isolation; cached results keep the same numbers.
- `RepositoryRevisionTest` (2 tests): real `ActivityRepositoryImpl` bumps on save, saveAll, saveStreams, saveLaps and
  updateTerrain, scoped to the current tenant.
- `GarminRepositoryImplTest`: one added test that Garmin HRV and heart-rate-zone writes bump the revision.
- Existing suite has no weakened or removed assertions.

Fail-on-old-code check (IMP-01): with the revision keys and listener registration removed from the five consuming
services, `CacheInvalidationAfterSyncTest` failed both tests (lines 191 and 227); the sources were restored from the
pre-revert copies and the tests pass again. For `AggregateCacheTest`, the pre-change services do not have the
revision-keyed aggregate API, so the cache/revision tests cannot pass on the old implementation.

Full suite results:

- Command: `JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:test`
- Result: `BUILD SUCCESSFUL in 3m 9s`, exit code 0.
- Test XML totals: `core` 844 tests, `runner` 545 tests; 0 failures, 0 errors, 0 skipped.
- `ModeIsolationIT` (5 tests, including the two Garmin tenant syncs) passes; its recorded XML time is 112.6 s
  including container/Spring overhead, versus the pre-IMP-06 suite that stalled past 600 s in `GarminRangeSync.kt:54`.
- Earlier targeted rerun after fixing shared test baseline state also passed: `AiPromptTest`, `PerformanceServiceTest`,
  `RaceServiceTest`, `TerrainSettingsTest`, `AggregateCacheTest`, `CacheInvalidationAfterSyncTest`.

Output equality check for IMP-02: before (detached worktree at `HEAD`) and after instances were started against the
same restored database copy and the same settings, and `/`, `/performance`, `/performance?period=30d`,
`/performance?zones=garmin`, `/race`, `/race/history` and `/load` were fetched. The only differences were the
stylesheet filename hash (expected from the CSS changes) and the AI panel block because the main checkout has `.env`
with an AI key while the detached worktree does not. All analysis/report page bodies, including per-window and
per-zone pages, were otherwise byte-identical.

## Performance measurements

Method: isolated Spring Boot instance on `127.0.0.1:8091` (`bootRun`, same machine, startup sync disabled, warm-up
disabled) pointed at a local PostgreSQL 17 copy restored from `deploy/backups/running-20261222-1332.dump` (631
activities). The before instance ran the detached `HEAD` worktree; the after instance ran the implementation working
tree. Each path received two warm-up requests, then five measured sequential requests in a fixed page order. All
responses were HTTP 200. Times are wall-clock `curl` time in milliseconds; medians of the five measured runs.

| Path | Audit baseline (ms) | Before median (ms) | After median (ms) | Change |
|---|---:|---:|---:|---:|
| `/` | 2089 | 2034 (range 1988–2412) | 674 (553–738) | -67 % |
| `/performance` | 2424 | 2584 (2172–2638) | 1263 (1168–1386) | -51 % |
| `/race` | 1683 | 1775 (1586–1894) | 86 (54–111) | -95 % |
| `/race/history` | 3032 | 2722 (2529–3245) | 1848 (1577–1929) | -32 % |
| `/load` | 1590 | 1531 (1405–1889) | 528 (506–724) | -66 % |

The audit baselines are shown for context; the direct before/after comparison uses the same restored database and
instance settings. Detailed before/after log observations:

- The first cold `/` request was 18.2 s before and 14.8 s after (JVM/DB warm-up and per-activity caches); the
  second warm `/` request was 2.63 s before and 0.72 s after.
- In the after-instance log, `Performance computed` appears twice in total: once for the default dashboard report and
  once for `/performance` with the distinct `period=all` (`PerformanceWindows.forPeriod(3650)`) key. Warm repeats do
  not recompute.
- `Load base` appears once for the warm sequence. `/race` overview is computed once for its window and reused;
  the second `Race overview` line comes from `/race/prep`, which intentionally uses a different `progressDays` window
  key.
- `/race/history` still spends about 1.8 s in the race-history assembly itself, which is not one of the aggregates
  cached by IMP-02; it benefits only from the cached performance report and load base.

## Browser verification

Checked in headless Chrome through CDP against an isolated after-instance on port 8091 with the restored data, at
**375, 390 and 1280 px** in **light and dark** themes on `/`, `/week`, `/performance`, `/load`, `/race/prep` and
`/recovery` (36 viewport/theme/page combinations). No console errors or runtime exceptions were reported.

- **IMP-03 (Week what-if label):** all six day forms on `/week` render a visible label `Afstand (km)` associated by
  wrapping label and `for`/`id` with the `name="km"` input. The form fields remain
  `week`, `days`, `mode`, `date`, `kind`, `km`. At 375/390 px the label sits above the input, the input is 44 px high
  on phones, the row does not overflow, and the `Bekijk` button stays beside it. Checked visually in light and dark at
  375/390 px and at 1280 px.
- **IMP-04 (meta text):** at 375/390 px light and dark, `.help > summary` computes to 12 px (was 11 px on pages such
  as `/performance`); the text center equals the circle center and the 19 × 19 circle is unchanged.
  `.dash-day-today` computes to 12 px (was 10 px); `.dash-days` still has seven columns and no horizontal overflow.
- **IMP-05 (tap targets):** at 375/390 px light and dark, `.profile-panel a` = 44 px (was 33), `.theme-choice button`
  = 44 px (was 30), `details.calc-settings > summary` = 44 px (was 36; 12 occurrences on `/performance`, 4 on
  `/recovery`, 1 on `/race/prep`), and `.date-field .date-pick` = 44 px (was 40 on `/recovery`, `/race/prep`).
  The open profile panel stays inside the viewport (top 58, bottom 286 px, no scrolling, links vertically aligned).
  At 1280 px the old desktop heights remain (links 33, theme buttons 30, calc summary 36, date pick 34), confirming
  the rules stayed phone-scoped. Screenshots were inspected for `/`, `/week`, `/performance`, `/recovery` and the
  profile menu in light/dark.
- Horizontal overflow was false on every tested page, viewport and theme.

Pre-existing observation outside this work: `/load` contains two elements with `id="w-band"` (lines 405/407 and
782/784 of the rendered page), which makes a strict DOM label-association scan report the second one as unlabeled.
The audit's IMP-03/04/05 scope did not include that markup, so it was left unchanged; it was not introduced by these
changes.

## Regression risks

- **Cache invalidation completeness:** any future write path that changes analysis inputs directly through a
  repository or native query must bump `DataRevision` (or clear the relevant cache). Current activity, stream, lap,
  terrain, Garmin, physiology and race-goal write methods all bump; the real-repository and sync tests cover the main
  paths.
- **Aggregate cache memory:** cached `PerformanceReport`, `LoadService.Base` and `RaceService.RaceOverview` objects
  are retained per tenant/day/parameters/revision. Listener eviction removes old entries on every write, and the key
  set is bounded by the number of parameter combinations in use. Reports hold summary data, not the full streams.
- **Cache keys and day boundary:** keys include the local day (`today()`), tenant key, data revision and relevant
  request parameters (`zonePref`, performance windows, race windows and focus goal). Configuration values such as
  load/performance/race properties are currently process-static; a future runtime settings change would need to be
  added to the key or invalidate the caches.
- **Direct unit-test construction:** services constructed without `DataRevision` keep the old uncached aggregate
  path, while revision-keyed per-item caches use revision 0. Production Spring wiring injects `DataRevision`; the
  observed warm-cache hits in the isolated instance confirm the bean reaches the services and repositories.
- **IMP-06 is test-only:** production Garmin rate limiting is unchanged (`pause: 2s`); only the integration-test
  Spring context uses `0s`. The mocked pagination/backfill branches are still exercised.
- **Phone CSS:** all new tap-target and typography changes are inside the `max-width: 640px` block or use the
  existing `--fs-2xs` token; desktop measurements were verified unchanged. The only layout-sensitive cases are the
  7-day dashboard strip and the narrow Week what-if row, both checked at 375 and 390 px.
- **Shared static test cache:** `PersonalBaselines` is static across unit tests; the new tests clear it in
  `@AfterEach` to avoid cross-test contamination. This was needed to keep existing prompt/performance tests
  independent when the new tests run in the same JVM.

## Incomplete items and scope notes

- `/race/history` is still around 1.85 s because the history assembly itself was not part of IMP-02's three cached
  aggregates; only its shared report/base inputs are cached.
- No explicit Mockito invocation-count test for the dashboard was added; IMP-02 uses the permitted
  cache-identity/repository-call tests plus code-path trace, logs and warm timings to show one report/basis call and
  cached aggregate reuse.
- The pre-existing duplicate `id="w-band"` markup on `/load` was not changed because it is outside the six verified
  items and the task forbids unrelated changes.
- No commit, push or deployment was performed. The isolated verification database container/volume, temporary
  Chrome instance and detached before-worktree were removed after the checks; the owner's `running-app`,
  `running-db` and `running_pgdata` volume were not touched.
