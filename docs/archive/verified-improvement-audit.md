# Running Coach — verified improvement audit

> **Archived 2026-12-23.** Frozen read-only audit of 22 December 2026. All six verified improvements (IMP-01 to
> IMP-06) are implemented; the implementation report is
> [`verified-improvement-implementation.md`](verified-improvement-implementation.md). Read this file only for the
> findings, evidence and acceptance criteria behind that pass. Current open work lives only in
> [`docs/improvement-plan.md`](../improvement-plan.md).

Date: 2026-12-22. Scope: read-only audit of the application as it exists in this repository and on a restored copy of the
production data (PostgreSQL 17, 631 activities, 2024-05-01 to 2026-12-22). No application source code was changed.
The owner's running stack was not touched.

## 1. Executive summary

The application is in good shape. The core analysis chain is cohesive: the Daily Advisor is the only daily training
authority, `core` holds the calculation rules, pages share the same verdicts through `com.running.analysis` and
`com.running.physiology`, and the existing tests cover the pure algorithms well. No arithmetic error, wrong formula or
misleading training verdict was verified in load, recovery, race prediction, patterns, deviations or the Daily Advisor.

The audit produced **6 verified improvements**:

| Priority | Count | Items |
|---|---|---|
| P0 — critical | 0 | — |
| P1 — high value | 1 | IMP-01 |
| P2 — valuable | 1 | IMP-02 |
| P3 — minor | 4 | IMP-03, IMP-04, IMP-05, IMP-06 |

The two most significant opportunities are:

1. **IMP-01 (P1, data quality):** per-activity analysis caches are not invalidated or keyed on the activity's current
   data. When Strava sync updates an edited or cropped activity, Belasting and Prestaties keep showing the old values
   until the app restarts. Reproduced on the audit data copy.
2. **IMP-02 (P2, performance):** aggregate analyses are recomputed on every page request and several times within one
   request. A warm dashboard request takes about 2.1 s on local data, of which ~0.6 s is four identical
   `PerformanceService.report()` runs and ~1.1 s is `LoadService.base()`. Other warm pages take 1.6–3.0 s.

The remaining items are small, concrete UI/accessibility corrections (one unlabeled input, two phone typography/tap
target floors) and one test-suite slowdown that makes the full runner test task exceed ten minutes.

Three independent frontend checks were run in Chrome against the audit instance (25 pages at 1440, 1280, 1024, 768,
390 and 375 px in light theme, and the same pages at 1280 and 375 px in dark theme): no horizontal overflow, no console
errors, and no other accessibility findings besides IMP-03/04/05.

## 2. Verified improvements

### [IMP-01] Invalidate or version per-activity caches when sync changes existing activities

**Priority:** P1

**Category:** Data quality / Backend (caching)

**Location:**
- `runner/src/main/kotlin/com/running/analysis/LoadService.kt` — `heavy()` (cache key at l.253, write at l.278)
- `runner/src/main/kotlin/com/running/analysis/PerformanceService.kt` — `analyze()` (key at l.267, write at l.270)
- `runner/src/main/kotlin/com/running/analysis/RaceService.kt` — `halves()` / `halvesCache` (l.188, l.205–206)
- `runner/src/main/kotlin/com/running/analysis/BestEffortService.kt` — `own()` / `streamCache` (l.60, l.71–81)
- `core/src/main/kotlin/com/running/strava/usecase/sync/impl/SyncStravaDataImpl.kt` — summary update l.79, detail/stream
  writes l.120–125
- No cache eviction is called after sync: `FrontendController.kt` (`/sync` l.496, `/fetch-all`, `/fetch-remaining`,
  `/backfill-streams`, `/backfill-laps`), `RaceController.kt` (`/race/strava-recheck` l.295), or
  `StravaSyncScheduler.kt` (`syncOnce()` l.72). `evict()` is only wired to tenant administration, account reset and
  physiology overrides.

**Current implementation:**
The heavy per-activity results are cached in memory for the lifetime of the process. The cache keys contain the
activity id and analysis/reference versions, but **not** the activity's stored data:

- `LoadService.heavy`: key = `(a.id, maxHr/restHr/zones, LoadAlgorithm.VERSION + trimpB + minHrCoverage)`. The cached
  `Heavy` is computed from the activity's `movingTime`, `distance`, `averageHeartrate`, `averageWatts`, `deviceWatts`,
  `isRun()` and the stream (`heavy()` l.251–278).
- `PerformanceService.analyze`: key = `(a.id, maxHr, VERSION + config.hashCode() + terrainSignature + classificationKey)`.
  `RunAnalysis` is computed from distance, moving time, HR, workout type, trainer flag, elevation, laps and stream.
- `RaceService.halves` caches the stream halves per activity id only.
- `BestEffortService.own` caches stream best efforts per activity id only.

Strava sync does update stored rows: every incremental sync rechecks the last 30 days
(`SyncStravaDataImpl.RECHECK_DAYS`), merges changed summaries (name, type, sport type, workout type, trainer, commute,
gear, distance, moving time, elapsed time, elevation, speeds), and re-fetches details and streams for cropped or
missing-detail activities. `executeFull()` (`/race/strava-recheck`) re-reads every summary. None of those paths evicts
the caches above.

**Verified problem:**
After an edit/crop of an existing activity, the app shows a mix of fresh and stale data until restart: volume and
activity detail use the new database values, while load, TRIMP, hard seconds, flat-equivalent distance, EF/steady
metrics, best efforts and race halves still use the old cached values.

Reproduced on the audit database copy with activity `21397531757` (Middagloop, 2026-12-19, 8012.5 m / 2698 s):

| Request | Before edit | After changing `moving_time` 2698→1000, `elapsed_time`→1000, `distance` 8012.5→3000 | Expected after fresh analysis |
|---|---|---|---|
| `/activity/21397531757` | 8.01 km, 5:37 /km, 44:58 | 3.00 km, 5:33 /km, 16:40 | fresh (correct) |
| `/load` weekly volume | 14.0 km, 1.3 u | 9.0 km, 0.9 u | fresh (correct) |
| `/load` 7-day load | **241 punten** | **241 punten** | lower (44:58 → 16:40 should reduce TRIMP) |
| `/load` last full week | **120 punten** | **120 punten** | lower |
| `/load` cardiovascular 28 days | **978 / 244 / 567 punten** | **978 / 244 / 567 punten** | lower |
| `/performance` HTML | — | byte-for-byte identical | should change |

The database row was restored to its original values immediately after the test. The direct SQL update simulates
exactly what `SyncStravaDataImpl` writes through `activityRepository.save(...)` / `saveStreams(...)` after a Strava
edit or crop. The same stale-cache path also applies when laps/streams are backfilled for an existing activity
(`RunAnalysis` and `halves`/best efforts depend on them; the cache keys do not include them).

**Proposed improvement:**
Make cache validity follow the stored activity data. Two feasible designs, in order of robustness:

1. **Revision/fingerprint in the key:** include the fields the cached value is derived from (for `Heavy`: moving time,
   distance, average HR, watts, device watts, run flag; for `RunAnalysis`: the summary fields + laps + stream version
   or detail-fetched timestamp; for `halves`/`own`: stream version), or a per-activity revision that is bumped on any
   write to activity/laps/streams.
2. **Explicit eviction after writes:** add an SPI callback (e.g. a cache-eviction port implemented in `runner`) and
   call it after every write path that changes existing activities, laps or streams, or after a sync that reports
   updates / new streams / new laps. `TenantEviction` already exists and evicts all tenant-scoped caches; wire a
   scoped eviction into the Strava sync/recheck/backfill jobs and controllers and the Garmin projection when rows are
   updated.

Do not simply shorten a TTL: a fixed TTL still returns misleading numbers for minutes after a sync and cannot know
whether data changed.

**Why this is genuinely better:**
- Pages reflect what the source (Strava/Garmin) actually contains after an edit, crop or replay; no restart is needed.
- Removes a silent contradiction between pages (volume/detail fresh, load/performance stale), which is exactly the
  kind of trust problem a training platform must avoid.
- Preserves measured data: the values are recomputed from the stored activity/streams, nothing is synthesized.
- Reuses the existing cache architecture and tenant scoping; no new storage.

**Validation:**
- Traced the sync write paths and every cache write/read site; no eviction exists on any sync/backfill path.
- Reproduced the stale behaviour via the audit database and HTTP checks above; reverted the row afterwards.
- Add a regression test: warm the analysis, change an activity's moving time/distance (or stream) in the repository,
  run the sync update path, and assert that `LoadService.snapshot()` / `PerformanceService.report()` / best efforts
  reflect the new data without creating a new service instance. Also test tenant isolation: evicting/changing tenant A
  must not invalidate or leak tenant B.
- Browser check: after changing an activity and syncing, reload `/load`, `/performance` and `/pbs`.

**Risk and complexity:**
Moderate. A revision field or fingerprint touches the repository/entity layer and caches; a full-tenant eviction is
simpler but temporarily drops warm caches after sync (the existing warm-up cost is seconds). The key must stay
tenant-scoped in multi-user mode (`TenantKey`). Bumping a revision must cover all writes (manual sync, startup/scheduled
sync, full recheck, stream/lap backfill, Garmin projection).

**Acceptance criteria:**
1. After editing/cropping an existing activity and completing the app's sync path, `/load`, `/performance`, `/pbs` and
   the activity page show recomputed values from the stored data without restarting the process.
2. Repeating the reproduction above changes the 7-day/28-day load and the performance analysis (not only volume).
3. New activities and unchanged activities continue to hit the caches (no regression in normal warm-page latency).
4. Cache values remain isolated per tenant; existing eviction paths and tests keep passing.
5. A regression test covers an edited activity end-to-end and fails against the current code.

---

### [IMP-02] Stop recomputing the same heavy aggregate analyses per request and per dashboard call

**Priority:** P2

**Category:** Performance / Architecture

**Location:**
- `runner/src/main/kotlin/com/running/analysis/PerformanceService.kt` — `report()` (l.373–512), `eligibleRuns()` (l.261)
- `runner/src/main/kotlin/com/running/analysis/LoadService.kt` — `base()` (l.289–376), `performancePoints()` (l.420–424)
- `runner/src/main/kotlin/com/running/analysis/RaceService.kt` — `advice()` (l.255–262), `overview()` (l.268+)
- `runner/src/main/kotlin/com/running/frontend/FrontendController.kt` — `dashboard()` (l.159–169)
- `runner/src/main/kotlin/com/running/analysis/DailyRecommendationService.kt` — `basis()` (l.44–…, calls
  `raceService.advice()` at l.59)
- `runner/src/main/kotlin/com/running/analysis/WeeklyPlanningService.kt` — `plan(snapshot, ...)` (l.46) calls
  `daily.basis(snapshot)` again

**Current implementation:**
Only the per-run parts are cached (`PerformanceService.cache` and `LoadService.cache`, hitting at `cache=570` and
`cache=631` in the logs). The aggregate layer is not cached:
- `PerformanceService.report()` calls `eligibleRuns()` (`findAll()`), loads all laps, resolves max HR from all runs
  and Garmin zones, maps/analyzes all 570 eligible runs, then rebuilds EF trends, Holm corrections, drift, critical
  speed, zone distributions, durability, long runs, intervals, power, consistency and the fitness view on every call.
- `LoadService.base()` documents itself as not cached as a whole; it calls `findAll()`, loads laps for all runs, Garmin
  rows, computes `reference`, `heavy` per activity (cached), day/week series, and calls `performancePoints()` which
  calls `performanceService.report()`.
- `RaceService.overview()` calls `base()` (all activities, laps, best efforts), `performanceService.report()`,
  `loadService.snapshot()`, `RaceModelFitter.choose()` and the forecast series.

**Verified problem:**
A single dashboard request runs `PerformanceService.report()` **four times** with identical arguments:
1. `loadService.snapshot()` → `base()` → `performancePoints()` → `report()`
2. `dailyRecommendationService.advice(snapshot)` → `basis()` → `raceService.advice()` → `report()`
3. `weeklyPlanningService.plan(snapshot, ...)` → `daily.basis(snapshot)` → `raceService.advice()` → `report()`
4. `FrontendController.dashboard()` explicit `performanceService.report()` at l.168

Measured on the audit instance (warm caches, 631 activities, local machine):

| Request | Response time | Log evidence |
|---|---|---|
| `/` | 2089 ms | `Performance computed … cache=570 ms=160`; `Load base … cache=631 ms=1130`; then 3 more `Performance computed` at 166 / 149 / 146 ms |
| `/performance` | 2424 ms | 2 × `Performance computed` (151, 136 ms) + `Load base` 1029 ms |
| `/race` | 1683 ms | 2 × `Performance computed` + `Load base` 967 ms + `Race overview race-v4 … ms=1608` |
| `/race/history` | 3032 ms | `Performance computed` 138 ms + `Load base` 1142 ms; remaining time in race-history work |
| `/load` | 1590 ms | `Performance computed` 145 ms + `Load base` 1084 ms |

So the identical `report()` call costs ~620 ms per dashboard request on top of a ~1.1 s `LoadService.base()`, and the
same full assembly is repeated on every reload even when no data changed. The per-run caches do their job; the waste
is aggregate loading and recomputation (and the duplicate `basis()`/`advice()` call).

**Proposed improvement:**
Two small, staged changes:

1. **One analysis per request:** assemble `DailyBasis` once and pass it to both `DailyAdvisor` and the weekly planner
   (the existing overload `WeeklyPlanningService.plan(snapshot, basis, ...)` already accepts a basis), and pass the
   computed `PerformanceReport` into `LoadService.base()`/`performancePoints()` or compute it once in the controller
   and pass it through. This removes the 4→1 duplicate report calls without changing any formula.
2. **Versioned aggregate cache:** cache `LoadService.base()`, `PerformanceService.report()` (keyed also by `zonePref`
   and `PerformanceWindows`) and `RaceService.overview()` (keyed by `RaceWindows` and focus goal) per tenant, keyed on
   a data version/revision (activities/laps/streams/Garmin rows/overrides/terrain settings). Invalidate it with the
   same mechanism as IMP-01 and register it in `TenantEviction`. The existing comment on `LoadService.base()` ("Garmin
   rows and windows change between requests") is addressed by including the data version in the key: windows are
   applied in `overview()`/`response()` after `base()`, and Garmin rows change only on sync.

**Why this is genuinely better:**
- Removes ~0.6 s of redundant work on every dashboard load and ~0.2–1.5 s of repeated aggregate work on Belasting,
  Prestaties and Wedstrijd pages, without altering any calculation or output.
- The existing per-run caches remain useful; the aggregate cache only skips re-reading 631 activities, laps and Garmin
  rows and rebuilding the same reports when input data is unchanged.
- Lower CPU/memory churn on the hosting machine (which also runs Postgres and backups) and snappier pages on phones.

**Validation:**
- Call-path trace and log measurements above on the audit data copy.
- After implementation: repeat the same warmed request sequence and check the logs show one `Performance computed` and
  at most one `Load base`/`Race overview` per request; compare response times and HTML output before/after.
- Regression test: a request-level test that counts `PerformanceService.report()` invocations for the dashboard (or
  asserts the cached report is returned unchanged for the same data version); a test that a data-version bump
  invalidates it.

**Risk and complexity:**
Moderate: stale aggregates are a real risk, so the cache must be invalidated on every data/override change (shared with
IMP-01). Caching full reports increases heap use modestly (a report is small; the heavy streams are not retained by
the report). Windows/zone preferences are part of the key. Start with step 1 (no cache risk) if a smaller change is
preferred, then add step 2 after IMP-01.

**Acceptance criteria:**
1. A dashboard request calls `PerformanceService.report()` and `DailyRecommendationService.basis()` once each.
2. With unchanged data, a warm `/`, `/performance`, `/load` and `/race` request reuses the cached aggregate results;
   logs show at most one computation per aggregate per data version.
3. Changed data (new/edited activity, stream/lap backfill, Garmin sync, physiology override, reset) invalidates the
   relevant cache; no stale value appears.
4. Per-window and per-zone parameters still produce the same report as before (HTML/output equality check on the
   audit data).
5. Existing performance/analysis tests pass; a warm dashboard gets measurably faster than the 2089 ms baseline.

---

### [IMP-03] Give the what-if distance field on Week a visible label

**Priority:** P3

**Category:** Frontend / UI/UX (accessibility)

**Location:** `runner/src/main/resources/templates/week.html` l.153–160

**Current implementation:**
The inline what-if form has a `<label for="whatif-<date>">Wat als je op deze dag iets anders doet?</label>` tied to the
`<select name="kind">`, followed by a distance input and a button:

```html
<label class="note-xs" th:for="'whatif-' + ${d.dateIso}">Wat als je op deze dag iets anders doet?</label>
<div class="filter-row">
    <select name="kind" th:id="'whatif-' + ${d.dateIso}">...</select>
    <input class="input-sm" type="text" inputmode="decimal" name="km" placeholder="km">
    <button class="btn btn-secondary btn-sm" type="submit">Bekijk</button>
</div>
```

**Verified problem:**
The `name="km"` input has no visible label, no `<label for>`, no `aria-label` and no `aria-labelledby`; its only hint
is `placeholder="km"`. In the browser audit (DOM scan at 1440, 1280, 1024, 768, 390 and 375 px, light and dark), this
was the **only** form field without an accessible label (the date-picker shadow inputs `*Iso` generated by
`rc.js` are hidden helper inputs and were verified not to be real fields). `docs/ui-guidelines.md` §13 requires a
visible label for every form field and forbids placeholder-only hints. A placeholder also disappears while typing and
is not announced as a name by all screen readers.

**Proposed improvement:**
Add a visible label for the distance field, consistent with the compact form, e.g. change the field to a small labelled
group (`<label th:for="'whatif-km-' + ${d.dateIso}">Afstand (km)</label>` with the id on the input, or a compact
visible `km` label inside the form). Keep the existing question label for the select. Alternatively, if the row is too
tight on phones, let the existing label describe the whole form (e.g. wrap the group in a fieldset with a legend and
give the distance input its own visible label) — do not use placeholder text as the only label.

**Why this is genuinely better:**
Completes §13 compliance for the only unlabeled field found; gives assistive technology a real name and keeps the
unit visible after typing. Small, contained change; no visual redesign.

**Validation:**
- Before/after DOM check: the input has an accessible name from a visible label (label `for`/wrapping label) and the
  browser scan returns no unlabeled fields.
- Visual check at 375/390 and 1280 px in light/dark; no horizontal overflow or squeezed button row.

**Risk and complexity:**
Very low. Only the Week what-if form template/CSS. Check that the new label does not break the compact row on 375 px
and that the existing select label association is unchanged.

**Acceptance criteria:**
1. The `name="km"` what-if input has a visible label associated via `for`/id (or wrapping label) in every rendered
   day form.
2. A DOM/accessibility check reports no unlabeled inputs on `/week`.
3. The what-if form still posts `week`, `days`, `mode`, `date`, `kind`, `km` unchanged and does not overflow at
   375 px.

---

### [IMP-04] Keep phone meta text at 12 px instead of 10–11 px

**Priority:** P3

**Category:** Frontend / UI/UX (typography)

**Location:**
- `runner/src/main/resources/static/css/app.css` l.1253 — `.help > summary { font: 700 11px/1 var(--font-body); }`
- `runner/src/main/resources/static/css/app.css` l.3012 — inside `@media (max-width: 640px)`:
  `.dash-day-today { font-size: 0.625rem; }` (10 px)

**Current implementation:**
`--fs-2xs` is 0.75rem (12 px) and the stylesheet comment states meta uses 12 px; §11 says use only the `--fs-*` scale
and no loose `font-size` in a component. Two rules still set literal values below 12 px: the circular `?` help summary
is 11 px on every viewport, and the dashboard week strip's "vandaag" label is explicitly reduced to 0.625rem (10 px)
on phones.

**Verified problem:**
Browser computed-style checks at 375 and 390 px (light and dark) found:
- `summary` of every `?` help badge computed at **11 px** on all pages;
- `.dash-day-today` ("vandaag") computed at **10 px** on `/` at 375/390 px.

`docs/ui-guidelines.md` §14 explicitly says "Meta text is never 11px on a phone: `--fs-2xs` is 12px there", and the
dashboard override goes even below that to 10 px. Both are small labels that are hard to read on a phone.

**Proposed improvement:**
Use the meta token instead of literals:
- `.help > summary`: `font: 700 var(--fs-2xs)/1 var(--font-body);` (the 19 px circle and its 45 px hit area stay; only
  the glyph becomes 12 px — verify the glyph fits and remains visually centred).
- `.dash-day-today`: remove the 0.625rem override or set `font-size: var(--fs-2xs)`; if the 7-column strip is tight,
  adjust letter-spacing/padding without going below 12 px.

**Why this is genuinely better:**
Meets the binding phone typography floor and the type-scale token rule; improves legibility of two labels that are
visible on every dashboard/phone view, without changing layout.

**Validation:**
- Re-run the computed-style script at 375/390 px; assert `>= 12 px` for `.help > summary` and `.dash-day-today`.
- Visual check of `/` week strip at 375/390 px (7 columns, "vandaag" may wrap or letter-space tighten; check no
  horizontal overflow) and of a page with a `?` badge in light/dark.

**Risk and complexity:**
Very low. Only two CSS declarations; watch the narrow 7-day strip for wrapping at 320–375 px.

**Acceptance criteria:**
1. At ≤640 px, both `.help > summary` and `.dash-day-today` compute to at least 12 px in light and dark.
2. No horizontal overflow on `/` or pages with `?` badges at 375 and 390 px.
3. Help badge glyph remains centred in its circle; the dashboard week strip still shows seven days per row.

---

### [IMP-05] Bring the remaining phone tap targets up to the 44 px floor

**Priority:** P3

**Category:** Frontend / UI/UX (touch accessibility)

**Location:**
- `runner/src/main/resources/static/css/app.css` l.328 `.profile-panel a` (33 px high)
- `runner/src/main/resources/static/css/app.css` l.339 `.theme-choice button` (30 px high)
- `runner/src/main/resources/static/css/app.css` l.1047 `details.calc-settings > summary` (36 px high)
- `runner/src/main/resources/static/css/app.css` l.831 + l.2748 `.date-field .date-pick` (44 × 40 px: `top/bottom: 2px`
  inside the 44 px field; only width is raised in the phone block)

**Current implementation:**
The phone block (`@media (max-width: 640px)`, starting around l.2740) raises `.btn`, form inputs, `.toc a`,
`details.explain > summary`, `details.more > summary`, `details.race-row > summary`, `.row-action`, `.sort-link`,
`.back-link`, `.check`, `.flash-close`, `.help-panel a` and `.ext-links a` to 44 px. The four controls above are not
covered and keep their desktop heights. The profile panel links and theme buttons are inside the always-available
profile menu on phones; `details.calc-settings` ("Instellingen voor deze berekening") appears on Prestaties,
Wedstrijdvoorbereiding and related pages; `.date-pick` is the calendar button on date fields.

**Verified problem:**
Measured in Chrome at 375 px (profile menu opened) on `/`, `/today`, `/week`, `/plan`, `/calendar`, `/activities`,
`/performance`, `/load`, `/race`, `/recovery`, `/settings`, `/race/prep`:
- `.profile-panel a`: 228 × **33 px** (Profiel en zones, Vraag AI, Instellingen)
- `.theme-choice button`: **30 px** high (Licht, Donker, Systeem)
- `details.calc-settings > summary`: **36 px** high (all occurrences on `/performance` and `/race/prep`)
- `.date-field .date-pick`: 44 × **40 px** on `/recovery` and other date fields

§14 sets 44 px for buttons and tap targets, with only two 36 px exceptions: links inside a table cell, and links
inside `.note-xs`/`.page-meta`. These controls are neither, so they fall below the binding floor; on a phone the
profile menu and the calendar/gear row are easy to miss or mistap.

**Proposed improvement:**
In the existing `@media (max-width: 640px)` block add:
```css
.profile-panel a { min-height: 44px; display: flex; align-items: center; }
.theme-choice button { min-height: 44px; }
details.calc-settings > summary { min-height: 44px; }
.date-field .date-pick { top: 0; bottom: 0; min-height: 44px; }
```
(adjust padding/spacing only if the menu becomes too tall; the panel is already scrollable/max-height constrained if
needed). Do not shrink any visual icon — only the hit area.

**Why this is genuinely better:**
All interactive controls on a phone meet the app's own 44 px touch floor, reducing mistaps in the profile menu,
calculation settings and date fields. Consistent with the already-covered controls; no layout redesign.

**Validation:**
- Re-run the 375 px tap-target script after opening the profile menu and on `/recovery`, `/performance`, `/race/prep`;
  assert every listed control has height ≥ 44 px (or ≥ 36 px only for the two allowed exceptions).
- Visual check light/dark at 375/390 px: profile panel still fits on screen; theme buttons remain aligned; date field
  button fills the field; no horizontal overflow.

**Risk and complexity:**
Low. CSS-only, scoped to the phone media block. Watch the profile panel height on small screens (three 44 px links,
three 44 px theme buttons, plus logout) — ensure it stays within the viewport or scrolls.

**Acceptance criteria:**
1. At 375 and 390 px, `.profile-panel a`, `.theme-choice button`, `details.calc-settings > summary` and
   `.date-field .date-pick` measure at least 44 px in the tap direction.
2. No horizontal overflow and no clipped profile panel on `/`.
3. Desktop layout at widths >640 px is unchanged.

---

### [IMP-06] Stop integration tests from sleeping through a real 2-second Garmin backfill pause

**Priority:** P3

**Category:** Architecture / Performance (test infrastructure)

**Location:**
- `runner/src/main/resources/application.yml` l.93–96 (`garmin.backfill.pause: 2s`, `chunk-days: 7`,
  `default-days: 730`)
- `runner/src/main/kotlin/com/running/config/AppConfig.kt` l.90–92 (`GarminSyncSettings.pauseMillis =
  properties.backfill.pause.toMillis()`)
- `core/src/main/kotlin/com/running/garmin/usecase/GarminRangeSync.kt` l.54 (`Thread.sleep` default), l.115 and l.128
  (`pause(settings.pauseMillis)`)
- `core/src/main/kotlin/com/running/garmin/usecase/GarminUseCases.kt` l.37 (`SyncGarminDataImpl`: first sync with no
  `lastSuccessDate` starts a 730-day backfill)
- `runner/src/test/kotlin/com/running/tenant/MultiUserIT.kt` l.15–26 (`@SpringBootTest` properties; overrides only
  `garmin.load.warm-up` and `garmin.race.warm-up`, not `garmin.backfill.pause`)
- `runner/src/test/kotlin/com/running/tenant/ModeIsolationIT.kt` l.151 and l.157 (synchronous `startSync(async = false)`
  for two newly provisioned Garmin tenants)

**Current implementation:**
Production Garmin sync deliberately pauses 2 seconds between 7-day chunks (`GarminRangeSyncSettings.pauseMillis`,
injectable as `pause`). Integration tests use the same Spring configuration; `MultiUserIT` does not override
`garmin.backfill.pause`. `ModeIsolationIT` provisions `mi_proj` and `mi_both` and runs `coordinator.startSync(async =
false)` for each; with no `lastSuccessDate`, the first sync runs the default 730-day backfill (105 chunks), sleeping
2 s between chunks via `Thread.sleep` in the real default lambda.

**Verified problem:**
A `./gradlew :runner:test` run in this audit reached 470 passing tests with no failures, then was still running
`ModeIsolationIT` when the 600 s timeout killed it. The stack at the stall was `GarminRangeSync.kt:54` in
`Thread.sleep`. By arithmetic, one 730-day backfill with 7-day chunks and 2 s pauses is 104 pauses × 2 s ≈ 208 s;
the test triggers two such syncs (~416 s) before counting the rest of the suite and Spring startup. The test task
therefore takes many minutes even with everything mocked, and CI/developer feedback is blocked behind real sleeps that
test nothing here.

**Proposed improvement:**
In `MultiUserIT`'s `@SpringBootTest(properties = [...])` (or a test profile) set:
```properties
garmin.backfill.pause=0s
```
Optionally also shorten the test backfill (`garmin.backfill.default-days=7` or `chunk-days=28`) if the mocked empty
chrome loop is still slow, and/or bind a test `GarminRangeSyncSettings` with pause 0. The production defaults stay 2 s.
`GarminRangeSync`'s `pause` parameter is already injectable, so this is configuration only; the same sync logic and
pagination branches are still exercised, only the wall-clock wait is removed.

**Why this is genuinely better:**
The full runner test suite becomes runnable in a normal feedback cycle and no longer hides failures behind a 10+ minute
timeout, while production Garmin rate limiting remains unchanged. No assertion is weakened.

**Validation:**
- Run `JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :runner:test` before/after and compare wall time;
  assert `ModeIsolationIT` passes with pause=0 and the suite completes well within 10 minutes.
- Confirm the test still calls the sync coordinator for both tenants and asserts the projected Garmin activity (no
  logic skipped).

**Risk and complexity:**
Very low. Test configuration only; verify the property binding accepts `0s`/`PT0S` for `Duration` and that no other
integration test relies on real pause timing. Keep production `pause: 2s`.

**Acceptance criteria:**
1. `:runner:test` completes without hanging and without a >10 minute timeout; `ModeIsolationIT` passes.
2. No `Thread.sleep(2000)` occurs during the mocked integration tests.
3. Production `application.yml` still sets `garmin.backfill.pause: 2s`; no application behaviour changes.

## 3. Backend and algorithm findings

Verified backend items are **IMP-01** (stale per-activity caches after sync edits) and **IMP-02** (repeated aggregate
analysis and lack of versioned aggregate caching), plus the engineering finding **IMP-06**.

Areas examined with **no verified improvement**:

- **Training load and recovery:** `LoadService`/`core` `DailyLoad`, `Rolling.window` vs `completeWindow`, `Ewma`
  (unknown days held rather than treated as zero — documented and internally consistent), `HardSessions`, TRIMP
  (including the documented unverified `trimpB = 1.92`), zone distributions, day evidence/unknown handling,
  `RecoveryService`/`PeriodAnalysis`. No arithmetic or double-counting defect was reproduced; the deliberate
  limitations in `docs/improvement-plan.md` §2 (including the critical-speed gate) were not re-proposed.
- **Performance analysis:** EF trends and Holm correction, steady-run comparability, drift/decoupling population,
  durability, long-run definition, intervals/HRR, power, consistency, fitness view, critical-speed assessment. No
  verified calculation error beyond the stale-cache issue in IMP-01.
- **Race prediction:** anchors, Riegel/model fitting, accuracy outcomes, pacing and forecast uncertainty. The
  730-day/GAP/terrain caveats are deliberate limitations; no new model was justified by evidence.
- **Daily Advisor and weekly planner:** authority remains in `core` (`DailyAdvisor`, `WeeklyPlanner`); the service
  layer only assembles inputs. The duplicate work on the dashboard is performance-only (IMP-02); recommendations and
  inputs are unchanged.
- **Physiology and zones:** precedence (manual → Garmin → estimate) is centralized in `Physiology`/`HrZones` and used
  consistently; no conflicting source of truth was found.
- **Garmin and Strava synchronisation:** incremental Strava sync (7-day overlap, 30-day recheck, full `/race/strava-recheck`,
  detail/stream fetch only for new/cropped/missing-detail rows) and Garmin range sync/coordinator/tenant isolation were
  traced; existing tenant/coordinator tests pass. The only verified issue is cache invalidation on writes (IMP-01).
- **Data quality/potential items not verified:** `parseStravaDate` falls back to `now()` when `start_date` is
  missing (`StravaApiClientImpl.kt` l.283–286), but in the audit data 0 activities have a null `start_date` and no
  test exercises the fallback; hard-coded `Europe/Brussels` in `LoadService.ZONE` and other services versus the
  per-activity timezone in `ActivityTime`, but all 631 stored activities have a CET/CEST timezone (`Europe/Brussels`,
  `Europe/Berlin`, `Europe/Vienna`, `Europe/Madrid`, `Europe/Paris`, `Europe/Luxembourg`), so no misdating was shown;
  `PersonalBaselines.of` tries not to cache when Garmin repository/overrides are absent, but production call sites
  pass `garminRepository`, and the 5-minute TTL works. None is reported as a verified improvement.
- **Deliberate limitations in `docs/improvement-plan.md` §2** (GAP-EF/terrain-aware race pacing validation,
  temperature/weather, future race pacing with a route profile/GPX, critical-speed 3.20 % vs 3.0 % gate, long-race
  extrapolation, moving a planned session and week snapshots/replay, terrain classification, multi-user launch) are
  excluded by definition and are not repeated here.

## 4. Frontend and UX findings

Verified frontend/UI items are **IMP-03** (unlabeled what-if km field), **IMP-04** (phone meta text 10–11 px) and
**IMP-05** (four phone tap-target groups below 44 px).

Browser checks performed against the audit instance using Chrome 151 via CDP:

- **25 pages** (`/`, `/today`, `/week`, `/calendar`, `/plan`, `/activities`, `/performance`, `/load`,
  `/load/response`, `/race`, `/race/prep`, `/race/history`, `/patterns`, `/deviations`, `/recovery`, `/physiology`,
  `/pbs`, `/history`, `/settings`, `/blocks`, `/compare`, `/compare-runs`, `/next-training`, `/ai`, `/pain`).
- **Widths:** 1440, 1280, 1024, 768, 390 and 375 px in light theme; 1280 and 375 px in dark theme (150 + 50 page
  loads).
- **Horizontal overflow:** none. `document.scrollingElement.scrollWidth` equalled the viewport width minus the
  scrollbar on every record; elements counted as outside the viewport were hidden help popovers, the off-screen
  skip-link and the hidden date-picker shadow inputs, not visible overflowing content.
- **Console errors:** none.
- **Unlabeled fields:** only `week.html` `name="km"` (IMP-03); the `*Iso` date inputs are hidden helper inputs
  generated by `static/js/rc.js` and are not visible form fields.
- **Computed font sizes below 11.5 px:** only `.dash-day-today` at 10 px on `/` phones and `?` help summaries at
  11 px (IMP-04).
- **Tap targets at 375 px:** profile menu links 33 px, theme buttons 30 px, `details.calc-settings > summary`
  36 px, date-pick button 40 px high (IMP-05). Checkboxes in table rows sit inside their `.check` label and were
  not counted separately.
- Other screens inspected via screenshots/HTML at 1440 and 375 px: dashboard composition, Dutch number/duration
  formatting, empty/unknown wording from `fragments.html`, glossary/limits blocks and tab navigation were consistent.
  No redesign or speculative visual change is proposed.

## 5. Dependencies and implementation order

| Order | Item | Depends on | Reason |
|---|---|---|---|
| 1 | IMP-06 (test pause=0) | — | Independent, tiny, and makes the test-suite feedback loop usable before code changes. |
| 2 | IMP-01 (cache invalidation/revision) | — | Data-integrity fix and defines the invalidation/revision mechanism that IMP-02 should reuse. Can use a scoped eviction SPI immediately; a revision field is the longer-term variant. |
| 3 | IMP-02 (dedupe + aggregate cache) | IMP-01 (for the cache stage; the per-request dedupe can land independently) | The aggregate cache must be invalidated on the same data changes; step 1 (compute once, pass `DailyBasis`/`PerformanceReport`) can be done before IMP-01 if desired. |
| 4 | IMP-03 (what-if label) | — | Independent template/UI fix. |
| 5 | IMP-04 (phone meta ≥12 px) | — | Independent CSS fix. |
| 6 | IMP-05 (phone tap targets 44 px) | — | Independent CSS fix; can be combined with IMP-04 in one CSS pass if preferred, but they address different defects. |

The two backend fixes should be validated together: after adding an aggregate cache, re-run the IMP-01 reproduction
(edit an activity in the audit copy, sync/evict, reload) to prove neither cache serves stale data.

## 6. Explicitly excluded findings

This section lists investigated items that were **not** reported as verified improvements.

**Verified but not improvements / already correct:**
- **Glossary/limits anchors:** `#begrippen` exists via `fragments.html :: glossary`; pages lacking `limits`/`glossary`
  were checked and the wording matches their data availability. No defect.
- **Navigation and deep-page/tab logic:** `Navigation.kt` and `NavigationTest` were reviewed; tests pass and tabs never
  point at unavailable pages for a tenant.
- **Garmin coordinator/tenant isolation:** one sync per tenant, coordinator/tenant tests pass; no cross-tenant leak
  found.
- **Strava incremental sync:** 7-day overlap, 30-day recheck, edited-summary merge, crop-triggered detail refresh and
  full recheck work as documented. (The cache problem after those writes is IMP-01, not a sync-logic error.)
- **Load/performance per-run cache correctness for unchanged data:** the per-run caches are tenant-scoped and hit as
  intended (`cache=570`, `cache=631`); the issue is only invalidation/keying on data changes (IMP-01) and missing
  aggregate caching (IMP-02).
- **Existing tests on disk:** JUnit result files from the previous run contain 848 tests with 0 failures; a fresh run
  in this audit reached 470 passing tests without failures before the 600 s tool timeout hit `ModeIsolationIT`
  (IMP-06). No failing-test defect was found.
- **Duplicate `weekStart` helper in `WeeklyPlanningService` and `PlanService`:** trivial duplication with no
  demonstrated impact; not worth a finding.
- **Loose `font-size` declarations in `app.css`:** 25 declarations outside `var(--fs-*)` were inspected; the ones
  with observable phone impact are IMP-04; others are symbol/icon sizes or legacy values with no verified user-visible
  defect, so they are not listed as separate improvements.

**Potential (not sufficiently validated; explicitly not verified improvements):**
- `parseStravaDate` `now()` fallback if Strava ever omits `start_date` — no such row in 631 activities, no
  reproduction.
- Hard-coded `Europe/Brussels` zone in several services versus per-activity `ActivityTime` — all stored activities are
  CET/CEST; impact unproven (future non-CET multi-user accounts would be a candidate to re-check after launch).
- Unverified algorithm thresholds/parameters (`trimpB = 1.92`, `RaceConfig`/`LoadConfig`/`PerformanceConfig`/patterns/
  deviations/Garmin matcher constants) and `ElevationQuality.kt` compiler warning "condition is always true" — no
  wrong result demonstrated on the owner data; changing thresholds without external validation would violate the
  audit rules.
- Dead/legacy uppercase tables observed in the restored schema (`ACTIVITIES`, `ACTIVITY_STREAMS`, `STRAVA_TOKENS`,
  `SYNC_STATUS`) — not touched or proven unused by the application; excluded as out of scope without evidence.

**Deliberate limitations (from `docs/improvement-plan.md` §2, kept as-is):**
- GAP-EF and terrain-aware race pacing validation (awaiting independent elevation/route profile).
- Temperature/weather (no temperature stream in Strava data; remains explicitly unknown).
- Future race pacing with a route profile/GPX (flat planning with explicit note stays).
- Critical-speed walk-forward gate at 3.20 % vs 3.0 % (do not relax).
- Long-race extrapolation (marathon from half-marathon anchors; warning and wide band stay).
- Moving a planned session and weekly snapshots/replay.
- Terrain classification (finished).
- Multi-user launch (separate pre-launch checklist; flag off, no active improvement work).

## 7. Final assessment

The greatest impact comes from **IMP-01** and **IMP-02**:

- **IMP-01** is the only finding that can make the app show misleading analysis results: after a Strava edit or crop,
  the load and performance analyses silently diverge from the stored activity until a restart. Fix it first and cover
  it with a regression test that exercises a sync edit across `LoadService`, `PerformanceService`, `RaceService` and
  `BestEffortService`.
- **IMP-02** then makes every page snappier without touching the algorithms: eliminate the four identical
  `PerformanceService.report()` runs and the duplicate `DailyBasis` in one dashboard request, then add versioned
  aggregate caching using the same invalidation contract as IMP-01. This should roughly halve the warm dashboard and
  reduce Belasting/Prestaties/Wedstrijd page times noticeably on the owner's data.

**IMP-03, IMP-04 and IMP-05** are small, low-risk UI/accessibility corrections that complete the app's own guidelines
(visible labels, phone meta type floor, 44 px touch targets) and can be done in one short frontend pass.
**IMP-06** removes a real wall-clock blocker from the test suite, making it practical to verify all of the above, and
should be the first cheap change.

No verified P0 issue and no verified algorithm/formula error or new-feature opportunity were found. The report
deliberately contains only the six evidence-backed improvements above; the deliberate limitations and unvalidated
potential items remain in section 6 rather than being inflated into recommendations.
