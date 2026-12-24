# Running Coach — verified improvement audit (23 December 2026)

> **Archived 2026-12-23.** Frozen read-only audit of 23 December 2026. All four verified improvements (AUD-01 to
> AUD-04) are implemented (commit `a2f122b`). Read this file only for the findings, evidence and acceptance criteria
> behind that pass. Current open work lives only in [`docs/improvement-plan.md`](../improvement-plan.md).

**Date:** 2026-12-23
**Scope:** Read-only audit of the application at commit `0e93faf` against a fresh copy of the production database
(PostgreSQL 17, 631 activities, data through 2026-12-22) running in an isolated audit instance. No application source
code was changed and the owner's running stack/database was not touched.

Browser checks were run in headless Chrome 151 through the DevTools protocol on 25 routes at 1440, 1280, 1024, 768,
390 and 375 px in light theme, and at 1280 and 375 px in dark theme (200 page/viewport/theme loads). Recalculation
evidence used warm HTTP requests and a Java Flight Recorder execution-sample profile of the audit JVM.

## 1. Executive summary
a
The application remains in good shape. The architecture is cohesive, the core analysis is pure and tested, measured
and derived values remain clearly distinguished, and the Daily Advisor is still the only daily training-decision
authority. The six improvements from the previous audit (IMP-01 to IMP-06) are implemented and were not re-reported.
No new calculation error, misleading training verdict or data-provenance problem was verified in this pass.

This audit produced **4 verified improvements**:

| Priority | Count | Items |
|---|---:|---|
| P0 — critical | 0 | — |
| P1 — high value | 0 | — |
| P2 — valuable | 2 | AUD-01, AUD-02 |
| P3 — minor | 2 | AUD-03, AUD-04 |

Ranked list:

| ID | Title | Priority | Effort | Risk | Expected benefit |
|---|---|---|---:|---|---|
| AUD-01 | Cache the per-day recovery report instead of recomputing it for every race and request | P2 | M | Low–medium | Removes 15 `RecoveryService.report()` computations from one warm `/race/history` request (350 of 543 request-thread JFR samples across eight warm requests) and benefits `/load`, `/recovery`, `/race` and prompt generation |
| AUD-02 | Give the `/ai` page and the shared AI side panel distinct element ids | P2 | S | Low | Fixes duplicate ids on `/ai` and makes the profile-menu AI panel display its answer/status/error in the panel instead of writing them to the page behind it |
| AUD-03 | Make the two `band` inputs on `/load` individually labelable | P3 | S | Low | Removes the duplicate `id="w-band"` and restores a real accessible label for the second `band` field |
| AUD-04 | Bring overridden phone controls back to the 44 px tap-target floor | P3 | S | Low | Fixes phone controls on six routes that measure 22–42 px high despite the 44 px phone rule |

The most significant opportunities are AUD-01 (a measured performance hotspot on an expensive page) and AUD-02 (a
user-visible interaction bug plus invalid duplicate ids). AUD-03 and AUD-04 are small, concrete accessibility/UI
corrections that share no root cause with the implemented IMP items.

## 2. Verified improvements

### [AUD-01] Cache the per-day recovery report instead of recomputing it for every race and request

**Priority:** P2

**Category:** Performance / Backend (caching)

**Location:**
- `runner/src/main/kotlin/com/running/analysis/RecoveryService.kt` — `report()` (l.60–67), `periodReport()` (l.69–77), `load()` (l.42–53); the service has no cache and no `DataRevision` dependency.
- Callers: `runner/src/main/kotlin/com/running/analysis/RaceService.kt` — `raceWeek()` (l.465–476, one report per day in the goal week) and `recoveryMorning()` (l.490–496, called for each race outcome in `history()` l.500+); `runner/src/main/kotlin/com/running/analysis/LoadService.kt` l.519; `runner/src/main/kotlin/com/running/frontend/RecoveryController.kt` l.121, l.132, l.151; `runner/src/main/kotlin/com/running/analysis/PagePromptService.kt` l.208, l.384; `runner/src/main/kotlin/com/running/analysis/AiAnalysisService.kt` l.278.
- Existing cache pattern to reuse: `runner/src/main/kotlin/com/running/analysis/PerformanceService.kt` l.196–224 (`TenantKey`, `DataRevision` in key/listener), `runner/src/main/kotlin/com/running/analysis/DataRevision.kt`, `runner/src/main/kotlin/com/running/tenant/MultiUserConfig.kt` l.156–174 (`TenantEviction` bean).

**Current implementation:**
`RecoveryService.report(date, windows)` loads Garmin rows (HRV, sleep, resting HR, Body Battery days and raw Body
Battery samples, stress) for the full look-back window and runs `RecoveryAnalyzer.analyze` every time it is called.
The result is not cached anywhere. `PerformanceService.report()` and `LoadService.base()` are revision-keyed per
tenant/day after IMP-01/IMP-02, but `RecoveryService` received no equivalent cache. `periodReport()` is likewise
uncached.

**Verified problem:**
A single warm `/race/history` request on the audit data copy computes `RecoveryService.report` **15 times**:
once through `LoadService.snapshot()` and once for each of its 14 past race dates through
`RaceService.recoveryMorning()`. The application log for one controlled warm request (HTTP time 1.228 s) contained
15 `Recovery computed recovery-v3 day` lines from the request thread and `Race history race-v4: races=14
predicted=13 ms=1187`. In a JFR execution-sample recording of eight warm `/race/history` requests (543 samples on
request threads), **350 samples (64.5% of all request-thread samples; 79.4% of the samples inside
`RaceService.history`) were inside `RecoveryService.report`**, 331 of them through `RaceService.recoveryMorning`.
The other warm pages reuse their revision-keyed aggregate caches; `/race/history` is the visible slow page
(1.4–1.8 s warm HTTP in the final check, with logged server `Race history` times of 1042–1585 ms across the warm
requests, versus 0.2–0.4 s for `/load` and 0.4–0.5 s for `/`).

The same method is also called on every `/load`, `/load/response`, `/recovery` and prompt request. Because the
underlying rows only change when Garmin syncs or physiology overrides change (both already bump `DataRevision`),
the same day is recomputed many times for identical inputs.

**Proposed improvement:**
Add the same tenant- and revision-aware cache pattern to `RecoveryService`:

1. Inject optional `dataRevision: DataRevision? = null` (default keeps existing direct-construction tests compiling)
   and register `{ tenant -> evict(tenant) }` in `init`.
2. Cache `RecoveryReport` in a `ConcurrentHashMap<TenantKey<ReportKey>, RecoveryReport>` keyed by tenant, `today`,
   the resolved `day` (`date ?: today`), `RecoveryWindows`, the sleep target minutes and `dataRevision.current()`
   (and similarly `PeriodReport` keyed by tenant, `today`, `kind`, end date, windows, sleep target and revision).
   When `dataRevision` is null, keep the current compute-directly behaviour, matching `PerformanceService`.
3. Add `RecoveryService` to the `tenantEviction` bean in `MultiUserConfig.kt` so tenant disable/reset clears entries.
4. Keep logging and analysis unchanged; only compute/log on a cache miss.

**Why this is genuinely better:**
The expensive Garmin reads and baseline analysis run once per tenant/day/revision instead of once per race date per
page view. On the measured data this turns the 15 report computations per warm `/race/history` request into cache
hits (a cold request after a revision bump computes each distinct day/window once), and `/load`, `/recovery` and
prompt requests reuse the same cached day report instead of recomputing on every request. It does not change any
calculation, provenance or decision authority: the cache stores the exact `RecoveryReport` already produced for the
current stored data.

**Validation:**
- Reproduced the repeated computation on the isolated audit instance with warm curl timing, application-log call
  counts and a JFR profile (`jdk.ExecutionSample`, stack depth 128) as described above.
- Proposed regression coverage: a counting `GarminRepository` + real `DataRevision`; assert two identical
  `report(day, windows)` calls return the same result with one repository read; a `revision.bump()`, different day,
  different `RecoveryWindows`, different sleep target or a new `today` recomputes; `periodReport` gets the same
  checks; tenant A and B do not share entries and `evict(tenant)` removes only that tenant. Add a warm-request test
  asserting `/race/history` no longer repeats the recovery calls, while existing `RecoveryTest`, `RaceServiceTest`,
  `LoadServiceTest` and controller output-equality checks still pass.

**Risk and complexity:**
Low–medium. The key must include every input that changes the report (`today`, resolved date, windows, sleep target,
data revision) and must stay tenant-scoped. Invalidation depends on the existing `DataRevision` coverage, which
already includes Garmin writes and physiology overrides; future write paths must keep bumping it. The cached objects
are compact summary reports, one per requested day, and are cleared by revision/tenant eviction. No stored schema or
page markup changes.

**Acceptance criteria:**
1. On the audit database, repeated warm `report(day)` calls for the same tenant/revision/windows/day perform no
   additional Garmin repository reads and emit no additional `Recovery computed` log lines.
2. A Garmin write or physiology override bump, a changed window/sleep target/date or a new day produces a fresh
   result; tenants remain isolated and tenant eviction clears the entries.
3. After a warm-up request, a further `/race/history` request logs no `Recovery computed` lines; the first request
   after a revision bump computes each distinct day/window at most once and returns identical rendered values, with
   its JFR share and response time measurably lower than the uncached baseline.
4. Existing core/runner tests pass, including `RecoveryTest`, `RaceServiceTest`, `LoadServiceTest` and multi-user
   isolation tests.

---

### [AUD-02] Give the `/ai` page and the shared AI side panel distinct element ids

**Priority:** P2

**Category:** Frontend / Accessibility / JavaScript

**Location:**
- `runner/src/main/resources/templates/ai.html` — page-owned AI result elements (l.72–78) and inline script references (l.115–118).
- `runner/src/main/resources/templates/fragments.html` — shared `aiPanel` fragment (l.629–635).
- `runner/src/main/resources/templates/layout.html` — includes `fragments :: aiPanel` on every page (l.116).
- `runner/src/main/resources/static/js/ai-panel.js` — resolves shared panel elements by id (l.26–29), runs the ask flow (l.253–300) and renders answers into them (`renderAnswer` l.356+).

**Current implementation:**
Every page gets the shared `aiPanel` dialog from `layout.html`, and `ai-panel.js` binds the dialog with
`document.getElementById('aiAnswer')`, `getElementById('aiStatus')`, `getElementById('aiElapsed')` and
`getElementById('aiError')`. The `/ai` page also renders its own inline AI card with the **same four ids**
(`aiStatus`, `aiElapsed`, `aiError`, `aiAnswer`) and its own inline script using the same `getElementById` calls.

**Verified problem:**
In the browser DOM of `/ai` (reproduced at all six light widths and at 1280/375 dark), each of the four ids occurs
twice: once in the `/ai` page card and once inside `#aiPanel`. `document.getElementById()` returns the first match in
document order, which is the page card; a direct DOM check confirmed the panel's elements are the second matches.
Because `/ai` has both forms when AI is enabled (`#askAiBtn` on the page and `#aiAsk` in the side panel), clicking
`#aiAsk` in the dialog makes `ai-panel.js` write the answer, error and busy/elapsed state into the page's hidden
elements behind the dialog rather than into the dialog the user is looking at. Duplicate ids are also invalid HTML
and duplicate `role="status"`/`role="alert"` live regions can be announced twice or from the wrong place.

**Proposed improvement:**
Keep the shared `aiPanel` ids as the single canonical set for `ai-panel.js` and rename the `/ai` page's own four
elements (for example `aiPageStatus`, `aiPageElapsed`, `aiPageError`, `aiPageAnswer`), updating only the inline
script in `ai.html` that reads them. Alternatively rename the shared fragment + `ai-panel.js`, but that touches every
page and should be avoided for a minimal fix. Add a regression assertion that the rendered `/ai` page has no
duplicate ids and that the page's own controls still bind to their renamed elements. (`AiControllerTest` currently
asserts only that the string `id="aiAnswer"` is present; that assertion continues to pass because the shared fragment
still supplies it.)

**Why this is genuinely better:**
The profile-menu "Vraag AI" panel works on `/ai` like it does on every other page, and `/ai`'s own prompt/answer form
keeps working independently. Duplicate ids and duplicate live regions disappear, improving assistive-technology
behaviour and eliminating fragile `getElementById` ordering.

**Validation:**
- Reproduced with browser DOM inspection: on `/ai`, `#aiAnswer`, `#aiStatus`, `#aiElapsed` and `#aiError` each
  have two matches; the first is outside `#aiPanel` and the second is inside it.
- Trace `ai-panel.js` l.26–29, l.253–300 and `renderAnswer` l.356+: all state and answer writes target those resolved references.
- Add a MockMvc/template test that counts each id in `/ai` and asserts each occurs exactly once (or use an HTML
  parser), plus a browser/CDP check that invoking the side panel writes only inside `#aiPanel` and leaves the page
  card untouched, and vice versa.

**Risk and complexity:**
Low. The change is contained to one template and its inline script, with no form field names, endpoints or CSS
classes changed. The only care needed is replacing all four inline-script references in `ai.html` and keeping the
shared fragment's ids untouched for `ai-panel.js`.

**Acceptance criteria:**
1. `/ai` renders each of `aiAnswer`, `aiStatus`, `aiElapsed`, `aiError` exactly once; the shared dialog owns those
   ids and the page card uses its own unique ids.
2. With AI enabled, submitting from the page card renders into the page card and submitting from the side-panel
   dialog renders/errors/busy state inside the dialog.
3. No duplicate ids remain on any of the 25 audited routes, and existing AI controller/JS behaviour tests pass.

---

### [AUD-03] Make the two `band` inputs on `/load` individually labelable

**Priority:** P3

**Category:** Frontend / Accessibility (duplicate ids)

**Location:**
- `runner/src/main/resources/templates/load.html` l.81 (`windowForm({'band'}, 'weken')`) and l.137 (`windowForm({'comp','band'}, 'componenten')`).
- `runner/src/main/resources/templates/fragments.html` — `windowForm` l.140–151: label `for="'w-' + k"` (l.143) and input `id="'w-' + k"` (l.145).

**Current implementation:**
`windowForm` derives both the label's `for` and the input's `id` only from the setting key (`band`), not from the
form/section. `/load` uses `windowForm` twice with the `band` key: once in the `#weken` section and once in the
`#componenten` section. Both inputs therefore render with `id="w-band"` and both labels render with
`for="w-band"`.

**Verified problem:**
In the browser DOM at 1280 px (and confirmed by the earlier template scan), `/load` contains two `#w-band` elements.
Both `label[for="w-band"]` elements have a `control` property that resolves to the first input in `#weken`, while
the second input in `#componenten` has `labels.length === 0`. Its visible label is therefore not programmatically
associated with it, and duplicate ids make the document invalid and ambiguous for assistive technology. This is the
pre-existing observation noted as out of scope in the archived implementation report; it is now verified as a
concrete label/accessibility defect.

**Proposed improvement:**
Make the generated id/form scope unique in `windowForm`, for example include the existing `anchor` argument:
`th:id="'w-' + ${anchor} + '-' + ${k}"` and the matching `th:for` on l.143. Form field `name="band"` values and
submission/query-preservation behaviour remain unchanged; no server code reads the DOM id. Verify no JavaScript or
tests rely on the old id (none were found in `runner/src/main/resources/static/js` or tests).

**Why this is genuinely better:**
Both inform fields have a valid one-to-one label association, clicking either label focuses the field next to it,
and `/load` has no duplicate ids. It also prevents future duplicate ids whenever another form reuses a setting key.

**Validation:**
- Reproduced in the audit browser: `document.querySelectorAll('#w-band').length === 2`; the `#componenten` input's
  `labels` is empty while both labels' `control` property points to the `#weken` input.
- A direct CDP mouse click on the `#componenten` label did not focus the adjacent input, confirming the broken
  association rather than only the duplicate-id count.
- Fix check: on `/load`, every `input` has exactly one associated label, each label's `control` is its own section's
  input, `document.querySelectorAll('[id]')` has no duplicates, and both forms still submit `band` with the
  unchanged partner settings and anchors.

**Risk and complexity:**
Very low. A template-only change; CSS and JavaScript use classes/names, and the existing labels remain visually
identical.

**Acceptance criteria:**
1. `/load` has no duplicate ids and both `band` inputs have distinct ids with matching `for` attributes on their own
   labels.
2. Clicking each label focuses/activates the input in the same section.
3. Both forms still preserve and submit the same query fields and anchors at desktop and phone widths.

---

### [AUD-04] Bring overridden phone controls back to the 44 px tap-target floor

**Priority:** P3

**Category:** Frontend / UI/UX (responsive accessibility)

**Location:**
- `runner/src/main/resources/static/css/app.css`:
  - `.pager select { min-height: 34px; }` l.927 (overrides the phone `select` rule l.2740 by specificity)
  - `details.picker > summary { min-height: 36px; }` l.1569 (not covered by the phone summary rule l.2767/l.2775)
  - `.compare-dock .btn-primary { min-height: 42px; }` l.1660 (overrides phone `.btn` rule l.2736)
  - `.block-form-foot .btn-primary { min-height: 42px; }` l.1934 (overrides phone `.btn` rule l.2736)
  - `.dash-updated { display: inline-flex; ... padding-bottom: 8px; }` l.2862 and phone rule l.3010 (no 44px minimum)
- Phone media block: `runner/src/main/resources/static/css/app.css` l.2726–2792.

**Current implementation:**
`docs/ui-guidelines.md` §14 requires 44 px phone tap targets for the listed controls (including buttons and the
summaries of `details.explain`/`details.more`/`details.race-row`), and the §7 pre-report checklist requires "tap
targets 44 px on a phone". Its only two documented 36 px exceptions are links in a table cell and links inside
`.note-xs`/`.page-meta`. The phone CSS block (l.2726–2792) also raises `.btn`/`.btn-sm` and `select`/`textarea` to
44px (l.2736, l.2740). However, the specific base rules listed above win over those generic phone rules or were never
included: the two primary buttons and the pager selects fall directly below the explicit CSS button and select
floors, and `details.picker > summary` and `.dash-updated` fall outside the two documented 36 px exceptions.

**Verified problem:**
Measured in the browser at 375 and 390 px (heights are theme-independent; the dark-theme 375 px scan recorded the
same tap heights):

| Route | Control | Measured height | Guideline floor |
|---|---|---:|---:|
| `/activities` | pager `<select>` ("20 per pagina…") | **34 px** | 44 px (phone `select` rule l.2740) |
| `/performance` | pager `<select>` ("10 per pagina…") | **34 px** | 44 px (phone `select` rule l.2740) |
| `/compare-runs` | `details.picker > summary` ("Lijst van trainingen") | **36 px** | 44 px (not one of the two 36 px exceptions) |
| `/blocks` | `details.picker > summary` ("Kies een wedstrijd als blok") | **36 px** | 44 px (not one of the two 36 px exceptions) |
| `/blocks` | `.block-form-foot .btn-primary` ("Vergelijk deze blokken ↓") | **42 px** | 44 px (explicit button rule) |
| `/activities` (after selecting 2 runs) | `.compare-dock .btn-primary` ("Vergelijk trainingen →") | **42 px** | 44 px (explicit button rule) |
| `/` | `.dash-updated` ("laatst bijgewerkt op …") | **22 px** | 44 px (not one of the two 36 px exceptions) |

`.compare-dock .btn-primary` is hidden until runs are selected, which is why it was not in the initial page-load
scan; selecting two rows made it visible and measured 42 px at both phone widths. All other listed controls, and the
badge summaries (whose `.help.help-badge > summary::after` pseudo-element extends the 24 px visual badge to a 44 px
hit area), passed; inline links in running text are intentionally excluded by the guideline's own comment at
`app.css` l.2777.

**Proposed improvement:**
Add phone-scoped rules inside the existing `@media (max-width: 640px)` block, leaving desktop dimensions unchanged:

```css
.pager select { min-height: 44px; }
details.picker > summary { min-height: 44px; }
.block-form-foot .btn-primary,
.compare-dock .btn-primary { min-height: 44px; }
.dash-updated { min-height: 44px; align-items: center; }
```

Place them after the generic phone rules so the later/specific selectors win; keep the existing 36 px table-cell and
`.note-xs`/`.page-meta` exceptions intact.

**Why this is genuinely better:**
All four standalone control types reach the 44 px phone floor the application already applies to buttons, selects and
the other disclosure summaries, reducing miss-taps on the pager, the run/block pickers, the primary comparison
actions and the dashboard sync link without changing desktop density or page flow.

**Validation:**
- Reproduced by CDP element measurements at 375 and 390 px, and in dark at 375 px; the `/activities` dock was
  measured after clicking two pick checkboxes to reveal it.
- Post-change check: measure the same controls at 375/390 light/dark; assert heights ≥44 px, no horizontal overflow
  on the 25 routes (the previous scan showed 0 px overflow everywhere), and verify desktop (≥641 px) heights remain
  unchanged. Re-check `/blocks` and `/activities` dock layout visually in both themes.

**Risk and complexity:**
Low. CSS-only, phone-scoped. The only layout-sensitive change is `.dash-updated` gaining height on phones; allow it
to wrap normally and verify the dashboard header at 375 px has no overflow.

**Acceptance criteria:**
1. At 375 and 390 px, light and dark, all seven measurements above (`pager select` on `/activities` and
   `/performance`, `details.picker > summary` on `/compare-runs` and `/blocks`, the block and dock primary buttons,
   and `.dash-updated` on `/`) measure at least 44 px high.
2. No horizontal overflow or overlapping controls on the affected routes at 375/390 px; desktop spacing and heights
   are unchanged.
3. The documented 36 px exceptions (table-cell links and `.note-xs`/`.page-meta` links) remain unchanged.

## 3. Backend and algorithm findings

The only new backend improvement verified is **AUD-01 (recovery-report caching, P2)**. It follows the existing
revision-keyed, tenant-scoped cache architecture and preserves all measured/calculated/estimated/unknown
distinctions: cached objects are the exact `RecoveryReport`/`PeriodReport` computations for the current stored data,
and `DataRevision` already covers the Garmin rows and physiology overrides that feed them.

No arithmetic, formula, data-provenance or decision-authority defect was newly verified in load, recovery, race
prediction, patterns, deviations, blocks or the Daily Advisor. The previous audit's calculation review and the tests
from IMP-01/IMP-02 remain valid; their implemented work was not re-proposed. The remaining uncached parts of
`/race/history` (`base()`, retrospective assembly) were not raised as a separate item because the measured dominant
hotspot is `RecoveryService.report` and broader history caching would overlap the already-delivered IMP-02 scope.

## 4. Frontend and UX findings

- **AUD-02 (P2):** duplicate ids between `/ai` and the shared `aiPanel` dialog misroute side-panel answer/status
  output; template fix.
- **AUD-03 (P3):** duplicate `w-band` ids on `/load` leave the second band input without an associated label;
  template fix.
- **AUD-04 (P3):** phone controls below the 44 px tap-target floor (`pager select` 34 px on two routes,
  `details.picker > summary` 36 px on two routes, block/dock primary buttons 42 px, `.dash-updated` 22 px);
  phone-only CSS fix.

The wider browser scan found no horizontal overflow, no console errors, no text below 11.5 px on any of the 200
page/viewport/theme loads, and no other visible unlabeled control or duplicate id beyond those above. Light and dark
themes showed the same findings.

## 5. Dependencies and implementation order

All four improvements are independent and touch different files/areas; none is a prerequisite for another.

Recommended order by value and risk:

1. **AUD-02** — low-risk template/script fix that repairs a real interaction on `/ai`.
2. **AUD-01** — backend cache with the largest measured performance benefit; implement with the listed cache-key,
   invalidation and tenant tests before touching anything else.
3. **AUD-03** — tiny template association fix on `/load`.
4. **AUD-04** — small phone-only CSS pass, verified at 375/390 in both themes.

If shipped together, run the full `:core:test` and `:runner:test` suite (Java 23), then repeat the CDP checks for
duplicate ids, label associations and phone tap heights on the audit copy.

## 6. Explicitly excluded findings

- **IMP-01 to IMP-06:** verified as already implemented in the current code (revision-keyed caches, dashboard
  single-computation path, Week what-if labels, 12 px meta text, selected phone tap targets and the test-only
  Garmin backfill pause); not re-reported.
- **Deliberate limitations in `docs/improvement-plan.md` §2:** GAP-EF/terrain-aware race pacing, temperature/weather,
  GPX/course-profile pacing, critical-speed 3.20 % vs the 3.0 % gate, marathon extrapolation from half-marathon
  anchors, moving planned sessions/weeksnapshots and the multi-user launch checklist remain intentionally as
  documented and were not treated as defects.
- **Daily Advisor authority and measurement provenance:** no finding was verified; no competing decision engine or
  synthesized measurement was proposed.
- **Native date-input mirror (false positive):** `rc.js` keeps the original `input[type="date"]` visually hidden
  (`.date-native`, `aria-hidden`, `tabindex=-1`, id suffix `Iso`) and creates a visible labelled text field that
  carries the original id. The automated label scan's report of the hidden mirrors as unlabeled is not a defect.
- **Visual badge tap targets (false positive):** the visual badge is 24 px, but `.help.help-badge > summary::after`
  extends the hit area to 44 px, so it meets the phone rule.
- **Inline prose links:** links inside running text (`Pijn loggen`, `Terugblik op wedstrijden`, etc.) were not
  raised; the guideline explicitly treats inline links in running text as an exception (CSS comment l.2777).
- **Other browser observations:** no overflow, console exceptions, or undersized meta text were found on the 25
  routes at the six widths and two themes; no other frontend change was justified.

## 7. Final assessment

The application has no critical correctness or reliability defect in this pass. The highest-value improvement is
**AUD-01**, because it removes a measured, repeatedly executed recovery computation from a warm page request and from
several other pages using the existing caching pattern; it should be implemented with the full key/invalidation and
tenant-isolation test set. **AUD-02** is the most visible user-facing bug fixed per line of change on `/ai`.
**AUD-03** and **AUD-04** are small accessibility/responsive clean-ups that align the rendered UI with the owner's
binding guidelines. All four preserve the current architecture, tenant isolation, data provenance and the Daily
Advisor's sole decision authority.
