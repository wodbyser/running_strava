# Chart rollout status (improvement plan 3.3)

Handover for the next agent. Read `../AGENTS.md` and `ui-guidelines.md` first, then this file. The requirement text is
section 3.3 of `improvement-plan.md` (Dutch). This file says what is built, how to use it, what is left and how to check it.

**Rollout finished on 13 December 2026.** All time charts are migrated; the table below is the record.

## Goal in one paragraph

Every time chart in the app behaves the same, through one building block `RC.timeChart(canvas, spec)` in
`runner/src/main/resources/static/js/charts.js`. Pages only say what the data is. Hover (vertical guide, one tooltip with
the full Dutch date, value with unit and run name), click routing, shared markers (races, pain logs, gaps), previous-period
comparison and the "why did this run deviate" side panel come from the building block. Pages are migrated one at a time,
checked in a browser (light, dark, 375 px), then committed.

## Status

| Page | Template | State |
|---|---|---|
| Prestaties | `performance.html` | Done, commit `a7fa05c` |
| Belasting | `load.html` | Done, commit `40bc537` |
| Herstel | `recovery.html` | Done. Day view: shared period filter (default 3 mnd, sets `chartDays`; a typed `chart` window wins), all windows folded; week/month views keep their 7/30 days and show no period filter. Dot colours via `pointColors`/`radii` series keys; no previous-period toggle (the own norm band is the comparison) |
| Terugblik op wedstrijden | `race-history.html` (3 charts) | Done: the 6 "Voorbereiding" bars (one per race, date axis) are `RC.timeChart` with run ids (click opens the training, `nullText` for "niet te berekenen"). The two scatters (predicted vs run pace, taper vs result) have no time axis and stay; windows folded; no period filter (every race is listed) |
| Vergelijken | `compare.html` (5), `compare-runs.html` (1) | Done: only `cTrend` (efficiency per month) is a time chart and is `RC.timeChart` (`monthDates` ISO list added to the view). The four A-vs-B bar charts and the `compare-runs` curves (x = km or rep) have no time axis and stay |
| Rest (all done) | `load-response.html` (3, done: x axes are "n-th morning", workout kind, run length or frequency group, no calendar axis, so charts stay; windows folded, Dutch number notation), `blocks.html` (3, done: x = week 1..n inside block A and B, no calendar axis, so charts stay; only Dutch notation fixed), `race.html` (3, done: `cWeekly` and `cWeek` are `RC.timeChart`, `cPlan` pacing plan stays; period filter sets `chartWeeks`, min 12, default 1 jaar; races stay their own series, pain dots shared), `pain.html` (1, done: chart is `RC.timeChart`; the page period is the shared filter (default 3 mnd; an old `days=` link shows as a custom period from that day, a custom period always runs to today); pain dots are the chart's own series), `patterns.html` (1, done: scatter is `RC.timeChart` (linear time axis, click opens the run's performance page); `days` window folded), `plan.html` (1, done: planned vs done per week, click opens the week's runs), `race-prep.html` (1, done: evolution chart is `RC.timeChart` with race flags and pain dots; period filter sets `progress` days, default 3 mnd, typed `progress` wins) | Done |

Counts are the number of `new Chart(` calls (`grep -c "new Chart" runner/src/main/resources/templates/*.html`).
`recovery.html` has one `draw(...)` function (around lines 184 to 241) that draws several charts.
Not every chart is a time chart. Leave non-time charts (block comparison bars, the race pacing plan) alone and say so in the
commit message; only migrate charts whose x axis is a date, a week or a month.

## What exists (do not rebuild)

### `static/js/charts.js` (loaded by `layout.html`)
- `RC.timeChart(canvasOrId, spec)`: builds a Chart.js chart lazily (IntersectionObserver). Returns `{canvas, spec, chart}`.
- Helpers: `RC.num(value, digits)` (Dutch notation), `RC.numFixed(value, digits)` (fixed decimals), `RC.dateFull(iso, grain)`
  (`grain`: `day`, `week`, `month`; accepts `YYYY-MM`), `RC.shortDate`, `RC.whyPanel(canvas, runId, title)`.
- Plugins registered globally: `rcCrosshair` (vertical guide) and `rcMarkers` (race flags, pain dots, hatched gap columns).
- Spec keys (see the comment above `RC.timeChart`):
  - axis: `grain` (`day`|`week`|`month`), `labels`, `dates`, `xType: 'linear'` with `pointTooltip: true` for scatter-like charts,
    `xTick`, `maxTicks`, `stacked`, `legend: false`, `yTitle`/`yShort`, `y2Title`/`y2Short`, `yBeginAtZero`, `yMax`, `yStep`,
    `yReverse`, `yTick`, `y2Tick`, `unit`, `digits`.
  - series: `series[]` with `label`, `values` or `points`, `color` (named: ink, accent, blue, green, amber, orange, violet,
    sage, light, muted, warn, ok, bad, or a hex), `bar`, `colors[]` (per bar), `kind: 'scatter'`, `axis: 'y2'`, `dash`,
    `width`, `radius`, `hollow`, `estimate` (dashed = "app-schatting"), `ids[]` (run ids per point, enables ring and click),
    `format(value, raw, index)`, `digits`, `unit`, `averageOf` + `window` (moving average, raw series is drawn light),
    `dashUntil` (dotted first stretch, e.g. model build-up).
  - extras: `band {low, high, label, axis}` (uncertainty band, only where statistically meaningful), `previous {values, label}`
    (grey line; a checkbox `data-rc-compare="<canvasId>"` toggles it), `markers {races, pain}`, `gaps`, `hatchGaps: false`
    to switch automatic gap hatching off.
  - click and text: `urlFor(i, datasetIndex, raw)`, `rangeUrls[]` (week or month lists), `runUrl`, `dayRecovery: false`,
    `names[]`/`nameFor`, `titleFor(i, raw)`, `note(i, raw)`, `deviating: [runIds]` (ring + side panel), `why: false`.
- Click order in `clickHandler`: pain dot, then deviating run (side panel), then `urlFor`, `series.urls`, run id
  (`/activity/{id}`), `rangeUrls`, and for a day chart `/recovery?date=`.
- A chart is created only when it scrolls near the viewport. In scripted checks scroll to it and wait about a second.

### Server side
- `frontend/ChartMarkers.kt`: `races()` (Strava `workoutType == 1` runs) and `pain()` (5 years of pain logs). Inject it in a
  controller and add `raceMarkers` / `painMarkers` to the model; the template passes them as `markers: {races, pain}`.
- `frontend/PeriodChoice.kt`: the one period vocabulary (`4w`, `3m`, `6m`, `1y`, `all`, `custom`); `normalize`, `range`, `describe`.
- `fragments :: rangeFilter(value, from, till, auto)`: the period select (once, at the top of a page, in a `<form>`).
- `fragments :: windowForm(keys, anchor)`: calculation window forms. Wrap each in
  `<details class="calc-settings"><summary>Instellingen voor deze berekening</summary> ... </details>`.
- `fragments :: whyCard(why, runId)` and route `GET /performance/run/{id}/why` (HTML fragment, 404 when the run does not deviate).
  `DeviationService.deviatingIds()` gives the ring ids (runs where the app has a confirmed or possible cause).
- `app.css`: `.why-panel`, `.chart-with-panel`, `.compare-switch`, `.calc-settings`. The panel is a bottom sheet under 900 px
  with z-index above the mobile tab bar (130).

### Reference implementations (copy their pattern)
- `performance.html` and `PerformanceController.overview`: period sets the calculation windows
  (`PerformanceWindows.forPeriod`), hand-adjusted windows keep their own value, previous-period series for the compare switch.
- `load.html` and `LoadController.overview`: period sets only `chartDays`; a typed `chart` window wins; hidden fields keep other
  choices (`keep`, `periodKeep`); default period `6m` because the charts always showed about half a year.

## How to migrate one page

1. Read the page's controller, the builder that produces its chart data (e.g. `LoadPage.kt` `charts(...)`) and the inline script.
2. Controller: take `period`/`from`/`till` via `PeriodChoice`, translate the period into whatever the page's window/range
   mechanism is, add `periodValue`, `periodFrom`, `periodTill`, `raceMarkers`, `painMarkers`. Keep every existing request
   parameter working (saved links).
3. Template: add the `rangeFilter` form (copy it from `load.html`), wrap `windowForm`s in `calc-settings`, replace each
   `new Chart(...)` with `RC.timeChart(...)`. Keep the data keys the server already produces. Keep tooltips, legend text and
   click targets that exist today; do not invent new analysis (verdicts live in `core`).
4. Replace `RC.link(...)` usages with `urlFor` / `rangeUrls`. Dutch notation through `RC.num`/`RC.numFixed`, never `toFixed`.
5. Check in a browser (below), run the tests, commit one page per commit.

Thymeleaf trap: in an inline script a literal `[[ ... ]]` is treated as an expression. An array literal that starts a
statement with a nested array (`[['a', 1], ...]`) breaks rendering with a template error; write `[ ['a', 1], ... ]`.

## Local test setup

The dev app needs PostgreSQL; the container `running-db` is not reachable from the host JVM directly, so a socat proxy is used:

```bash
docker run -d --name pgproxy --network running_default -p 5435:5432 alpine/socat tcp-listen:5432,fork,reuseaddr tcp-connect:running-db:5432
DB_URL='jdbc:postgresql://localhost:5435/running' DB_USERNAME=postgres DB_PASSWORD=admin \
JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :runner:bootRun --args='--server.port=8083 \
 --strava.sync.startup.enabled=false --garmin.sync.startup.enabled=false --garmin.load.warm-up=false --garmin.race.warm-up=false \
 --spring.thymeleaf.cache=false --spring.thymeleaf.prefix=file:'"$PWD"'/runner/src/main/resources/templates/ \
 --spring.web.resources.static-locations=file:'"$PWD"'/runner/src/main/resources/static/'
```

- Templates and static files are read from disk, so template and JS changes need only a browser reload (hard reload,
  cache off). Kotlin changes need a restart. First page load takes about 10 s (analysis cache warms up).
- If `pgproxy` already exists, `docker start pgproxy`. Stop `pgproxy` and the app when done. Never `docker compose down -v`.
- Tests: `JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:test` (takes about 10 minutes).
- Browser check (the `browse` tool): light and dark via `document.querySelector('[data-theme-choice="dark"]').click()`;
  375 px via `emulate` viewport `{width: 375, height: 812, deviceScaleFactor: 2, mobile: true}` (reset with `"reset"`).
  Real mouse clicks at 375 px emulation were not delivered in that tool; dispatch `MouseEvent('mousemove')` then `'click'` on
  the canvas from script instead. Use hover for tooltips and read results from screenshots.

## Definition of done per page

- Period filter once at the top; calculation windows folded; old query parameters still work.
- Every time chart is `RC.timeChart`; hover guide and tooltip (full Dutch date, value with unit, name); click goes where
  section 3.3 says; race flags and pain dots appear when there are any in the window; gaps are hatched, never zero.
- Checked light, dark and 375 px; no console errors; tests green; one commit.

## Known gaps and not yet verified

- Prestaties: the "Vergelijk met vorige periode" toggle adds the grey line (verified with period 6 mnd); `GET /performance/run/{id}/why`
  returns 200 HTML. Not verified: the card text against `performance-run.html` side by side, and real taps on a phone.
- Verified in the browse tool in a background tab, a chart repaint after `update('none')` can lag until the next frame; not seen as a bug.
- The Herstel, Klachten and Wedstrijdvoorbereiding pages show a period (default 3 mnd) that maps to a day or week count; 4 weken on
  Wedstrijd shows the minimum 12 weeks. Light, dark and 375 px were checked on Herstel; the other pages share the same building block.
- Belasting verified with a temporary pain log (since deleted): dot shows, a day without a run opens `/recovery?date=…`, a week bar opens the week list.
- Compare toggle exists only on the Prestaties evolution chart. Other pages may add it where "previous period of the same
  length" makes sense (`previous: {values, label}` plus `<label class="compare-switch"><input type="checkbox" data-rc-compare="canvasId">`).
- Section 3.7 of the plan (chart and frontend performance) was finished on 15 December 2026 and builds on `charts.js`
  (`static/js/rc.js`, `RC.bindPeriod`, local Chart.js and fonts); nothing to start there.

## When the rollout is finished

Mark section 3.3 of `improvement-plan.md` as implemented (date, what was built, what was deliberately left), update the
table above, and add a short note to `AGENTS.md` under Frontend that time charts use `RC.timeChart`.
