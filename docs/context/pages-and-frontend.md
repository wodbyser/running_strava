# Pages, controllers and frontend

## Page request pattern

Every HTML page follows the same path:

```
route (frontend/*Controller, or tenant/web, garmin/web)
  → analysis service (LoadService, RecoveryService, ...) reads stored data,
    calls core rules, and caches per tenant/day/data revision
  → *PageBuilder / *Text object (runner/analysis) builds a view model with Dutch text/formatting
  → Thymeleaf template with layout.html + fragments.html (+ optional page script/data)
  → app.css tokens/components; charts via RC.timeChart(charts.js) or plain Chart.js
```

Controllers are thin: parse query params (period/window/dates/ids), call the service/page builder, add model
attributes (`title`, `p`, `w`, `spec`, `glossary`, ...), return the template name. Computed on demand; only `POST`
mutates state. `NoStateChangingGetTest` guards that GET routes never sync/change state. Query parameters are
passed as `@RequestParam params: Map<String, String>` on period-driven pages (every period adjustable, see
`docs/ui-guidelines.md` §6).

## Route → controller → template map

Main pages (templates are `runner/src/main/resources/templates/`, controllers in `runner/src/main/kotlin/com/running/`):

| Route (GET unless noted) | Controller | Service / core entry | Template | Notes |
|---|---|---|---|---|
| `/` | `frontend/FrontendController.dashboard` | `LoadService`, `DailyRecommendationService`, `DashboardPageBuilder` | `dashboard.html` | Vandaag dashboard; empty state when no runs; prompt page `today` |
| `/today` | `frontend/TodayController.today` | `DailyRecommendationService`, `DailyAdvicePageBuilder` | `today.html` | Full advice; `/today/prompt`, `/today/prompt/download` |
| `/history` | `frontend/HistoryController.history` | `DailySnapshotService`, `DailySnapshotPageBuilder` | `history.html` | `?date=YYYY-MM-DD`; immutable snapshots |
| `/activities` | `frontend/FrontendController.activities` | `ActivityRepository`, filter helpers | `activities.html` | Old `/rate-training` redirects here; picker starts compare-runs |
| `/activity/{id}` | `FrontendController.activityDetail` | `TrainingRatingService`, `BestEffortService`, `ActivityRepository` | `activity.html` | `/activity/{id}/export`; fastest 1 km from the GPS stream (`BestEffortFinder`), Strava `max_speed` as indicative GPS peak; run explanation via `/performance/run/{id}/why` → `why-run.html` fragment |
| `/rate-training/{activityId}` | `FrontendController.rateTrainingAssessment` | `TrainingRatingService` | `rate-training-detail.html` | Old detail route; `/rate-training` redirects |
| `/pbs` | `FrontendController.pbs` | `BestEffortService` | `pbs.html` | Best efforts computed on demand |
| `/plan` | `frontend/PlanController.plan` | `PlanService`, `PlanPageBuilder` | `plan.html` | `POST /plan/save` |
| `/calendar` | `frontend/CalendarController.month` | `CalendarService` | `calendar.html` | month calendar with advice; `?month=&day=` |
| `/week` | `frontend/WeeklyController.week` | `WeeklyPlanningService`, `DailyRecommendationService`, `WeeklyPlanner` | `week.html` | query `week`, `days` (7/14), `mode=OPTIMIZE_PLAN\|RECOMMEND`, what-if; `GET /week/data` JSON, `GET /week/prompt`; `POST /week/plan`, `/week/what-if`, `/week/unavailable` |
| `/load` | `frontend/LoadController.overview` | `LoadService`, `LoadPageBuilder` | `load.html` | response tab `/load/response` (`load-response.html`); `GET /load/data` JSON for chart fetch |
| `/recovery` | `frontend/RecoveryController.recovery` | `RecoveryService`, `RecoveryPageBuilder` | `recovery.html` | `GET /recovery/data` JSON; `POST /recovery/garmin-update`; sleep card has local `Analyseer slaapfasen` details panel with `Vraag AI` (`page=sleep`) |
| `/performance` | `frontend/PerformanceController.overview` | `PerformanceService`, `PerformancePageBuilder` | `performance.html` | `GET /performance/data` JSON; run detail `/performance/run/{id}` → `performance-run.html` (query `wind=true` enables the default-off weather/wind checkbox; `wind`, `weather` and per-rep wind stay hidden by default); `/performance/run/{id}/why` → `why-run.html`/fragment; `POST /performance/run/{id}/elevation-ignore` |
| `/compare` | `FrontendController.compare` | `PeriodComparisonService` | `compare.html` | period comparison; `/compare/prompt`, `/compare/prompt/download` |
| `/compare-runs` | `frontend/RunComparisonController.compareRuns` | `RunComparisonService` | `compare-runs.html` | `?ids=` list; prompt routes |
| `/blocks` | `frontend/BlocksController.blocks` | `BlockService` | `blocks.html` | `fromA/tillA/fromB/tillB`, `weeks`, `w=true` |
| `/patterns` | `frontend/PatternController.patterns` | `PatternService`, `PatternPageBuilder` | `patterns.html` | period via `PatternWindows.from(params)` |
| `/deviations` | `frontend/DeviationController.deviations` | `DeviationService`, `DeviationPageBuilder` | `deviations.html` | period via `DeviationWindow.from(params)` |
| `/race`, `/race/entry`, `/race/prep`, `/race/history` | `frontend/RaceController` | `RaceService`, `RacePageBuilder`s | `race.html`, `race-prep.html`, `race-history.html` | `/race/entry` redirects to prep when a future goal exists else race; `GET /race/data`; `POST /race/goal`, `/race/goal/{id}`, `/race/goal/{id}/delete`, `/race/strava-recheck` |
| `/pain` | `frontend/PainController.page` | `PainService`, `PainPageBuilder` | `pain.html` | `POST /pain/log`, `POST /pain/{id}/delete` |
| `/physiology` (and `/coach` redirect) | `frontend/PhysiologyController.page` | `PhysiologyService`, `PhysiologyPageBuilder`, `PhysiologyOverrides` | `physiology.html` | `POST /physiology/override`, `/physiology/reset`, `/physiology/zones` |
| `/terrain` | `frontend/TerrainController.terrain` | `TerrainService`, `TerrainPageBuilder` | `terrain.html` | `POST /terrain/{id}`, `/terrain/bulk`, `/terrain/{id}/route` |
| `/ai` | `FrontendController.aiPrompt` | `AiAnalysisService` | `ai.html` | Overall historical prompt; `/ai/download`; in-app answer via `POST /ai/answer` (`frontend/AiController`); `GET /ai/prompt?page=` JSON for panel |
| `/next-training` | `FrontendController.nextTraining` | `DailyRecommendationService` + `AI` | `next-training.html` | prompt routes |
| `/sync`, `/fetch-all`, `/fetch-remaining`, `/backfill-streams`, `/backfill-laps` | `FrontendController` POSTs | use cases via `StravaSyncCoordinator` | redirect | rate budget + one Strava op per tenant (busy redirect + flash) |
| `/auth/strava`, `/callback` | `strava/adapter/StravaOAuthController` (single-user) or `tenant/web/TenantStravaOAuthController` (flag on) | `ExchangeStravaCode` | redirect | OAuth code exchange |
| `/garmin/sync`, `/garmin/backfill`, `/garmin/status`, `/garmin/progress`, `/garmin/matches/review`, `/garmin/matches/report` | `garmin/web/GarminSyncController` | `GarminSyncCoordinator`, sync view, matcher | JSON responses | sync/status/review endpoints used by `/backfill` UI (`backfill.html`); start endpoints return 202/409/503 JSON |
| `/login`, `/register`, `/setup` | `frontend/LoginController`, `tenant/web/RegisterController`, `SetupController` | Spring Security / `TenantRegistry` | `login.html`, `register.html`, `setup.html` (standalone, no layout) | multi-user flows |
| `/settings`, `/settings/terrain`, `/settings/terrain/default`, `/settings/garmin`, `/settings/reset` | `tenant/web/SettingsController` / `OwnerSettingsController` | `AppSettings`, terrain settings, tenant reset | `settings.html`, `settings-owner.html` | `/backfill` (`BackfillController`) for invited users; `/settings/terrain/default` sets the default for new activities only |
| `/admin/users` (+ POST invites/disable/enable/delete) | `tenant/web/AdminUsersController` | `AdminUsers` | `admin-users.html` | only with multi-user flag, OWNER only (404 otherwise) |
| `/unavailable` | `tenant/web/Capabilities.kt` `UnavailableController` | `CapabilityMatrix` | `unavailable.html` | multi-user flag only |
| `/analysis/summary`, `/analysis/activities` | `analysis/AnalysisController` | legacy JSON | — | internal/legacy |
| `/export`, `/activity/{id}/export`, prompt downloads | `FrontendController` / controllers | text/CSV builders | — | download endpoints |

Other HTTP infrastructure: `ChartMarkers` (shared chart JSON markers: race/pain/gap), `RunHeaders`, `PeriodChoice`
(period normalization), `FlashText` (flash messages), `AiModelAttributes` (model list for UI), `frontend/Navigation.kt`.

## Layout, fragments and styling

- `layout.html`: HTML shell (`th:replace="~{layout}"` in every normal template), head with `theme.js`, `app.css`,
  Chart.js vendor, `rc.js`, `dates.js`, `charts.js`; topbar (sections from `@nav.sections(navPath)`), profile menu
  (Profiel en zones `/physiology`, Vraag AI `/ai`, Instellingen `/settings`, Gebruikers `/admin/users`), mobile tabbar,
  footer with source label, `ai-panel.js`; body block uses `content` fragment. Standalone pages: `login.html`,
  `register.html`, `setup.html`.
- `fragments.html`: shared UI pieces — `pageHead(title, meta, promptPage, actions)`, `conclusion(...)` (the one hero
  verdict card), `trendConclusion(...)`, `tile(...)` (KPI tile with sparkline), `limits(...)`, `emptyState(...)`,
  `glossary(...)`, `windowForm(keys, anchor)` (adjustable period form bound to params), `tabs(...)` (sub-tabs),
  `compareViews(...)`, `runHeader(...)`, `goalCard(...)`, `whyCard(...)`, `badge(...)`, `toneWord(...)`, `help(term)`
  popover, `recoveryHero(...)`, `recoveryComponents`, `todayFit(...)`, `rangeFilter(...)`, `dataBlock`, `aiPanel`.
  Reuse these before adding new markup.
- `static/css/app.css` is the single stylesheet with design tokens (light/dark) and components; **no inline CSS** or
  `<style>` blocks in templates.
- Charts: **always** `RC.timeChart(canvas, spec)` from `static/js/charts.js` for any time-axis chart (hover,
  click routing, markers, theme retheme, mobile); charts without time axis stay plain Chart.js. `spec` is rendered by
  the controller into a JSON model attribute (`charts` map or `spec`). Helpers: `rc.js` (`window.RC`: CSS tokens,
  theme/palette translation, number/date/url helpers, `RC.periodUrl`, `RC.bindPeriod` fetch-and-swap for period
  changes), `charts.js` (`RC.timeChart`, `RC.whyPanel`, click handler, tooltips, bar/line/band datasets),
  `dates.js` (`RCDate` Dutch date formatting from ISO dates rendered by server helpers), `theme.js` (dark toggle,
  persisted), `ai-panel.js` (opens panel from `[data-ai-open]`, calls `/ai/prompt`, question UI, `/ai/answer`).
- `PerfDates` (`runner/.../analysis/PerfDates.kt`) formats dates server-side in Dutch for templates; `Format`
  (`core/.../strava/analysis/Units.kt`) formats numbers/pace/distance. Do not rely on Thymeleaf locale (fixed `en`).
- Nav: `frontend/Navigation.kt` `NavPlan` is the single table of sections (`TODAY`, `PLANNING`, `TRAINING`,
  `ANALYSIS`, `RACE`), tabs, and `PathRule` prefix→section/tab mapping (order matters: more specific prefixes first);
  `@nav` bean exposes `sections(path)`, `tabs(path)`, `activeSection`, `sectionLabel`, `isProfilePage`; templates
  never hardcode nav links. `NavigationAdvice` puts `navPath` in every model.

## Navigation, pages and capabilities (multi-user)

- Adding a page: add controller route + template; if it is a main destination, add a `NavTab` and a `PathRule` in
  `Navigation.kt` (order specific → general); add a `PageCapability` entry in `tenant/web/Capabilities.kt`
  `CapabilityMatrix` for the honest Strava/Garmin/BOTH matrix (and its note); update `NavigationTest`/
  capability tests; add a `PromptPage` entry only if the page has its own AI prompt; regenerate
  `docs/context/file-index.md`.
- `TenantCapabilities` (`@tenantCaps`): `mode()` returns the tenant's `DataMode` (STAVA/GARMIN/BOTH/UNSET; behaves
  like BOTH when multi-user is off), `available(path)` hides tabs whose page is NOT_AVAILABLE, `sourceText()` for the
  footer. `CapabilityInterceptor` redirects NOT_AVAILABLE GET pages to `/unavailable?page=...` and attaches
  `capabilityNote` for PARTIAL pages; OWNER and the single-user owner are exempt. Matrix data-collection/JSON endpoints
  (`/data`, `/prompt`, `/download`, `/export`) are skipped.
- `docs/multi-user-capabilities.md` explains the matrix per page; read it before adding a Garmin/Strava-dependent page.

## AI prompt / "Vraag AI" panel

- `PromptPage` (`runner/.../analysis/PromptContext.kt`) lists pages with a prompt (TODAY, WEEK, PLAN, NEXT_TRAINING,
  COMPARE_RUNS, COMPARE_PERIODS, BLOCKS, ACTIVITY, LOAD, LOAD_RESPONSE, RECOVERY, SLEEP, PERFORMANCE, PATTERNS, RACE,
  PAIN, DEVIATIONS) and their query-string keys.
- `PagePromptService.build(page, params)` builds a `PromptContext(title, text, downloadName)` for one page using the
  page's own data and the existing `AiAnalysisService` builders; read-only, only called when the panel opens.
- `pageHead(..., promptPage, ...)` renders the "Vraag AI" button with `data-ai-page`; `ai-panel.js` calls
  `GET /ai/prompt?page=&...`, then `POST /ai/answer` with the prompt + chosen free model. `AiChatService` enforces
  guardrails (`docs/ai-integration.md`): free-model allowlist, hourly session limit, one in-flight call, size/timeout
  limits; key server-side only. Full-page prompts (`/ai`, `/today/prompt`, `/week/prompt`, `/compare-runs/prompt`,
  `/compare/prompt`, ...) render `ai.html` with a download route.
- AI text is explanatory, labels provenance (measured/calculated/estimated/unknown) and never decides training or
  makes a verdict that the app itself did not make. Follow `docs/ai-integration.md` and existing prompt tests
  (`AiPromptTest`, `AiRunComparisonPromptTest`, `PagePromptPainGuardrailTest`, `PagePromptZoneProvenanceTest`).

## UI rules to follow (binding summary — full text in `docs/ui-guidelines.md`)

1. **Conclusion first**: every page opens with the shared hero card (`fragments :: conclusion`) giving the verdict in
   one sentence, then the numbers, then "hoe het werkt"/method folded or as plain explanation.
2. **Professional and premium**: consistent tokens/components, light and dark mode, works at 1280 px and 375 px;
   designed empty and error states; one component and one name per job.
3. **Charts over tables**: show evolution with a time-axis chart; tables only where needed (details/accessibility).
4. **Plain Dutch**: short sentences, no internal jargon; explain hard terms with `fragments :: help`/glossary; one
   name per thing; Dutch number formatting (`Format`) and Dutch dates (`PerfDates`/`RCDate`); counts use
   singular/plural words (`Format.plural`), never `(en)`/`(s)` notation.
5. **Every period adjustable** via `windowForm`/period choice; URLs carry the period so views are shareable; a
   hand-typed window under "Instellingen voor deze berekening" wins over the top-level period. `windowForm` hints
   compare with the period's own default (`wBase`, set by `/performance`) when present; the static spec default is
   only the fallback for pages without a page period.
6. **Honest**: label measured vs calculated vs estimated vs unknown (`badge`, provenance); never fill missing data;
   show data limits where relevant (`limits`); no medical claims.
7. **Check in a browser before reporting**: start the app (`./gradlew :runner:bootRun -Dspring.profiles.active=dev`
   or Postgres), inspect changed pages in light/dark at 1280/375 px; verify no console errors or layout breaks.

## Frontend tests that exist

`NoStateChangingGetTest`, `NavigationTest`, controller tests (`AnalysisServicesTest`, `Block*/Calendar/Compare/
Pain/Plan/Recovery/Race/Pattern/Week/History controllers`, `TerrainControllerTest`, `SettingsTerrainControllerTest`,
`DutchNumberFormattingTest`, `PagePrompt*Test`, `CompareManyRunsTest`, `ActivitiesFilterTest`, `PerfDatesTest`).
Add/extend controller or page-builder tests when changing page logic; golden text/number tests when changing
formatting. Templates are not unit-tested; verify visually.
