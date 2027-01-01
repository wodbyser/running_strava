# Running Coach — verified improvement audit (1 January 2027)

> **Status update (2027-01-01):** AUD-23 to AUD-27 are implemented, with regression tests and rendered-page checks.
> This file keeps the original Phase 1 audit findings and acceptance criteria. IDs continue after AUD-22
> (implemented in `d097ade`).

**Date:** 2027-01-01
**Scope:** Full-app Phase 1 audit: current source and tests, the live PostgreSQL database `running` (read-only
queries: 641 activities, 579 runs with GPS stream, 15 daily advice snapshots) and the rendered HTML of all main
pages served by the existing `running-app` container on host port 8082 (read-only `GET`s). The owner's container was
not stopped or restarted and no data was modified. Headless-Chrome screenshots were not taken in this phase; the
illustrated browser checks under "Validation" are the checks to run after implementation.

## 1. Executive summary

The application is still in good shape: the pure `core` rules are tested, provenance is intact, the Daily Advisor
remains the single daily decision authority, and the previous audits (AUD-01 to AUD-22) are implemented. The
calculations themselves held up; the defects found are in what a secondary page *shows* of data the app already
computes correctly, in day-relative wording on future days of the week page, and in two small UI/grammar details.

There is **1 P1** defect that directly contradicts the app's honesty rule: the daily snapshot page (`/history`)
labels the 28-day load **sum** as "Gemiddelde week" and shows 1.097,3 punten, while the same snapshot's difference
fact says +109,0 % and the Belasting page shows the real weekly average of 274 punten. One more P2 wording defect
(future days on `/week` say "vandaag") and three small P3 defects complete the list.

| Priority | Count | Items |
|---|---:|---|
| P0 — critical | 0 | — |
| P1 — high value | 1 | AUD-23 |
| P2 — valuable | 1 | AUD-24 |
| P3 — minor | 3 | AUD-25, AUD-26, AUD-27 |

### Ranked list

| ID | Title | Priority | Effort | Risk | Expected benefit |
|---|---|---:|---|---|---|
| AUD-23 | Daily snapshot shows the 28-day load sum as "Gemiddelde week" | P1 | S | Low | `/history` shows the real weekly average (274,3 punten) that matches the +109,0 % difference and `/load`, instead of a 4× inflated figure (1.097,3) |
| AUD-24 | Future days on `/week` say "vandaag" | P2 | S | Low | The week page no longer tells the owner on 1 January that he "vandaag" planned Saturday's long run or Sunday's rest day, or that a future run "past vandaag" |
| AUD-25 | Singular grammar missed in two count texts | P3 | S | Low | `/history` and `/race/history` say "1 waarde" and "1 van 4 herstelwaarden wijkt af" instead of "1 waarden" / "wijken" |
| AUD-26 | Today hero repeats parentheses around the goal | P3 | S | Low | `/today` reads "Doel: Sofico Marathon Gent (marathon) · over 79 dagen" like the dashboard instead of "(marathon) (over 79 dagen)" |
| AUD-27 | Static inline CSS on the `/load/response` table | P3 | S | Low | One class in `app.css` replaces the last static `style=` attribute in a template, per the UI rules |

The most valuable item is **AUD-23**: the snapshot page is the immutable record of what the app advised and on which
inputs, so a mislabeled load figure there undermines trust in the app's provenance.

## 2. Verified improvements

### [AUD-23] Daily snapshot shows the 28-day load sum as "Gemiddelde week"

**Status:** Implemented (1 January 2027).

**Priority:** P1

**Category:** Accuracy / Honesty (snapshot provenance and display)

**Location:**
- `runner/src/main/kotlin/com/running/analysis/DailySnapshotService.kt` — `loadContext` (l.117–123).
- `runner/src/main/kotlin/com/running/analysis/DailySnapshotPage.kt` — `loadFacts` (l.239–241).
- `core/src/main/kotlin/com/running/load/Load.kt` — `WindowSum.perWeek` and `Rolling.differencePct` (l.399–436).
- `runner/src/main/kotlin/com/running/analysis/LoadPage.kt` — the correct weekly average (l.515–517).

**Current implementation:**
`DailySnapshotService` stores `acute = overview.acute.sum` and `chronic = overview.chronic.sum`, but labels the
chronic source `"Gemiddelde belasting over ${input.chronicDays} dagen"` and `DailySnapshotPage` renders that row as
`"Gemiddelde week (${c.load.chronicDays} dagen, punten)"`. The percentage in the same snapshot is computed from
`overview.differencePct`, which `Rolling.differencePct` calculates from `chronic.perWeek`, not from the sum.

**Verified problem:**
On the real snapshot of 1 January 2027 (`daily_advice_snapshot` row, `context_json`):

- `acute.value = 573.3541`, `chronic.value = 1097.2682`, `differencePct.value = 109.0115`.
- `/history` rendered: "Gemiddelde week (28 dagen, punten) **1.097,3**" directly above "Verschil met je gemiddelde
  week **+109,0 %**". A reader comparing 573,4 with 1.097,3 gets a 48 % *drop*, not a 109 % *increase*.
- `/load` rendered the same data correctly: "Gemiddelde week daarvoor (28 dagen) **274 punten** (28 van 28 dagen
  bekend)". 573,4 against 274,3 is indeed +109 %.
- `/today` and `/race/prep` agree with `/load` (573 punten, 209 % of the average week; 573,4 / 274,3 = 209 %).
- The stored chronic value is the 28-day sum (1097,3 = 4 × 274,3), not the average week the label promises.
- There are 15 existing immutable snapshots with this stored shape. Snapshots are insert-only and must not be
  rewritten or migrated destructively.

**Proposed improvement:**
Keep the stored `chronic` sum for compatibility, add an additive nullable `chronicPerWeek` (and optionally
`chronicKnownDays` for transparency) to `SnapshotLoad`, and capture `overview.chronic.perWeek` there with source
`"Gemiddelde week over ${input.chronicDays} dagen"`. Render the "Gemiddelde week" row from `chronicPerWeek` when
present. For legacy snapshots where it is null, show the stored `chronic` value under the truthful label
`"Som van je belasting over ${chronicDays} dagen"` instead of calling a sum an average week. No existing snapshot
JSON is rewritten.

**Why this is genuinely better:**
Every page then shows the same weekly average the comparison is based on, the snapshot's own two facts agree, and
old snapshots are shown honestly rather than with a wrong label. No load calculation or verdict changes.

**Validation:**
- Unit test in `runner/src/test/kotlin/com/running/analysis/DailySnapshotServiceTest.kt` with acute 573,35 and
  chronic sum 1097,27 / perWeek 274,32 / difference +109,01: assert the snapshot page shows "274,3" (Dutch notation)
  in the Gemiddelde week row, keeps "+109,0 %", and that a legacy snapshot without `chronicPerWeek` labels its
  value as a 28-day sum.
- Rendered-page check of `/history` and `/history?date=2027-01-01` at 1280 and 375 px in light and dark; compare
  with `/load` and `/race/prep`.
- `JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:test`.

**Risk and complexity:**
Low, small. Additive nullable JSON field (no Flyway, no snapshot rewrite), display and capture only; no algorithm or
threshold changes, so no `VERSION` bump for the load rules. Existing tests and old snapshots keep working.

**Affected tests/pages:** `DailySnapshotServiceTest`, `/history`, `/load`, `/today`, `/race/prep`.
**Docs:** mention the added snapshot field in `docs/context/data-and-multi-user.md` if snapshot shape is documented
there (currently only table-level).

**Acceptance criteria:**
1. A new snapshot shows the weekly average load (274,3 punten on the current data) and the percentage difference
   agrees with it and with `/load`.
2. Existing snapshots show their stored sum with the label "Som van je belasting over 28 dagen" (not as an average
   week), without rewriting stored JSON.
3. `:core:test` and `:runner:test` pass, including the new regression test.

---

### [AUD-24] Future days on `/week` say "vandaag"

**Status:** Implemented (1 January 2027).

**Priority:** P2

**Category:** Frontend / UX (truthful wording, one source of truth)

**Location:**
- `core/src/main/kotlin/com/running/coach/DailyAdvice.kt` — `fromPlan` plan/rest reasons (l.555 and l.590).
- `core/src/main/kotlin/com/running/coach/WeeklyPlan.kt` — `weekAdvice` (l.530–536).
- `core/src/main/kotlin/com/running/coach/WeeklyPlan.kt` — `futureDay` calls `DailyAdvisor.recommend` for every
  future date (l.288–350).

**Current implementation:**
`DailyAdvisor` writes plan reasons in the present day's voice ("Je hebt vandaag … gepland.", "Je hebt vandaag een
rustdag gepland."). `WeeklyPlanner` reuses the same advisor for every day of the week, including days after today,
and `weekAdvice` has the same "past vandaag in je gebruikelijke weekritme" text.

**Verified problem:**
With today = Friday 1 January 2027, the rendered `/week` page shows:

- Saturday 2 January card: "Je eigen planning — **Je hebt vandaag** progressieve lange duurloop … (24,0 km)
  gepland."
- Sunday 3 January card: "Rust gepland — **Je hebt vandaag** een rustdag gepland."
- With `?mode=RECOMMEND`, Saturday 2 January card: "Deze week — Lange duurloop **past vandaag** in je gebruikelijke
  weekritme. De verdeling komt uit je eigen trainingsgeschiedenis; de dag zelf is opnieuw gecontroleerd."

The day is in the future, and the same page also has a "Verwachting" label; "vandaag" is wrong and contradicts the
day card.

**Proposed improvement:**
Make the day reference part of the core input instead of hard-coding "vandaag": add an optional relative-day field
to `CoachInput` (default `"vandaag"` so `/today`, `/history` and existing callers are unchanged) and use it in the
two plan reason texts and the `weekAdvice` text. In `WeeklyPlanner.futureDay`, pass a neutral phrase such as
`"deze dag"` (or the weekday wording used by the card). The wording stays in `core`, not in the runner/template.

**Why this is genuinely better:**
The week page stops contradicting itself and the owner's plan on future days is described as what it is: a planned
session for that day. Today's advice text stays exactly as before.

**Validation:**
- Tests in `core/src/test` and `runner/src/test/kotlin/com/running/analysis/WeeklyPlanningServiceTest.kt`: a
  future day's reason contains the relative-day phrase and never "vandaag"; today's advice still says "vandaag".
- Rendered check of `/week` in both `OPTIMIZE_PLAN` and `RECOMMEND` modes at 1280 and 375 px, light and dark.
- `:core:test` and `:runner:test`.

**Risk and complexity:**
Low, small. Wording-only in `core`; no advice kind, rule, threshold or plan status changes.

**Affected tests/pages:** `DailyAdvice` tests that assert "Je hebt vandaag", `WeeklyPlanningServiceTest`, `/week`
(and the week day "Waarom en aanpassen" panel).

**Acceptance criteria:**
1. A day after today on `/week` never says "vandaag" in its plan or week-distribution reason.
2. Today's `/today` and `/week` advice text is unchanged.
3. Tests pass, including a regression test for a future planned day and a future generated day.

---

### [AUD-25] Singular grammar missed in two count texts

**Status:** Implemented (1 January 2027).

**Priority:** P3

**Category:** Frontend / UX (Dutch wording)

**Location:**
- `runner/src/main/kotlin/com/running/analysis/DailySnapshotPage.kt` — `recoveryFacts` (l.252).
- `runner/src/main/kotlin/com/running/analysis/RaceService.kt` — recovery line in the race recap (l.496).

**Current implementation:**
The snapshot fact formats the count with `"$it waarden"` unconditionally. The race recap formats
`"${s.deviating.size} van ${s.componentsWithData} herstelwaarden wijken af van je norm"` unconditionally. Other
places in the app already use singular handling (e.g. `DailyAdvice.kt` l.759, `Format.plural` introduced in AUD-18).

**Verified problem:**
On the rendered pages for the current data:

- `/history` (snapshot 1 January 2027): "Afwijkende herstelwaarden **1 waarden**".
- `/race/history` (Kerstloop Brugge): "**1 van 4 herstelwaarden wijken af** van je norm (HRV)" — also the verb
  should be singular: "1 van 4 herstelwaarden wijkt af".

**Proposed improvement:**
Format the snapshot count with `Format.plural(it, "waarde", "waarden")` and make the race recap verb/noun agree with
`deviating.size == 1` ("1 van 4 herstelwaarden wijkt af van je norm (…)" versus "2 van 4 herstelwaarden wijken
af …"). Reuse the existing shared plural helper where it fits; keep the phrase in `core` if the sentence belongs
there.

**Why this is genuinely better:**
The two remaining count texts read as correct Dutch and match the plural fix from AUD-18.

**Validation:**
- Unit tests: snapshot page with `deviatingComponents = 1` shows "1 waarde" and with `3` shows "3 waarden";
  race-history view with one deviating component shows "wijkt af", with two shows "wijken af".
- Rendered check of `/history` and `/race/history` at 1280 and 375 px, light and dark.

**Risk and complexity:**
Low, trivial. Strings only.

**Affected tests/pages:** `DailySnapshotServiceTest`, `RaceServiceTest`, `/history`, `/race/history`.

**Acceptance criteria:**
1. Count 1 renders singular noun and verb; other counts keep plural.
2. No other "(en)"/"(s)" or count grammar changes.
3. Tests pass.

---

### [AUD-26] Today hero repeats parentheses around the goal

**Status:** Implemented (1 January 2027).

**Priority:** P3

**Category:** Frontend / UX (wording and consistency)

**Location:**
- `runner/src/main/resources/templates/today.html` — hero goal fact (l.25).
- `runner/src/main/kotlin/com/running/analysis/DailyAdvicePage.kt` — `days` text (l.154).
- Compare `runner/src/main/kotlin/com/running/analysis/DashboardPage.kt` — dashboard race line (l.246) using
  "· over … dagen".

**Current implementation:**
`DailyAdvicePage.goalName` already produces "Sofico Marathon Gent (marathon)" and `goalDays` produces "over 79
dagen". The template wraps `p.goalDays` in parentheses again: `' (' + ${p.goalDays} + ')'`.

**Verified problem:**
The rendered `/today` hero says "Doel: **Sofico Marathon Gent (marathon) (over 79 dagen)**" — two parenthetical
groups and a space before the second opening parenthesis. The dashboard shows the same goal as "Sofico Marathon
Gent (marathon) · over 79 dagen".

**Proposed improvement:**
Use the dashboard's separator in the today template: render `p.goal` followed by ` · ` and `p.goalDays` when
present. Optionally move the goal-plus-days phrase into one core helper so `/today`, the dashboard and the snapshot
page share it; at minimum the template no longer adds a second pair of parentheses.

**Why this is genuinely better:**
The main hero fact reads cleanly and matches the dashboard wording; no meaning changes.

**Validation:**
- Test/assertion on the rendered `/today` H1/hero fragment (or the page model/template test) that the goal line
  contains "· over 79 dagen" and no ") (".
- Rendered check of `/today` at 1280 and 375 px in light and dark.

**Risk and complexity:**
Low, trivial. Template/wording only.

**Affected tests/pages:** `/today`, optionally a small template/controller test.

**Acceptance criteria:**
1. `/today` shows the goal and days without doubled parentheses and in the same style as the dashboard.
2. Tests pass.

---

### [AUD-27] Static inline CSS on the `/load/response` table

**Status:** Implemented (1 January 2027).

**Priority:** P3

**Category:** Frontend / Architecture (UI rules)

**Location:**
- `runner/src/main/resources/templates/load-response.html` — deload table cells (l.126).
- `docs/ui-guidelines.md` — "there is no inline CSS in the templates" (l.14) and the binding rule "one
  stylesheet (`app.css`) and its tokens … no inline CSS".

**Current implementation:**
Line 126 renders `<td … style="white-space: pre-line; vertical-align: top;">` for every cell in the "Rustweken"
table. It is the only static `style=` attribute outside dynamic `th:style` width/height bindings in the templates;
the other templates use classes from `app.css`.

**Verified problem:**
Grep of `runner/src/main/resources/templates/*.html` finds this single static inline style (in addition to
deliberate dynamic `th:style` percentages used for bars and widths). It is a direct violation of the documented
rule and would not inherit theme/spacing tokens if the table style changes.

**Proposed improvement:**
Add one class in `runner/src/main/resources/static/css/app.css` (e.g. `.deload-table td { white-space: pre-line;
vertical-align: top; }` or a shared `.table-wrap td.cell-lines` utility) and replace the attribute with that class
(and a class on the table/wrapper). No visual change intended.

**Why this is genuinely better:**
The last static inline style disappears; the multi-line cells and top alignment stay identical, and the stylesheet
stays the single place for table presentation.

**Validation:**
- Browser check of `/load/response` with the "Rustweken" section's "Toon de cijfers als tabel" opened at 1280 and
  375 px, light and dark: multi-line cells still break on their newlines and align to the top.
- Existing `:runner:test` suite (e.g. `LoadServiceTest`) passes.
- Optional template check: no static `style=` attribute remains in `templates/load-response.html`.

**Risk and complexity:**
Low, trivial. CSS class extraction only.

**Affected tests/pages:** `/load/response`; `LoadServiceTest`; `app.css`.

**Acceptance criteria:**
1. No static `style=` attribute remains in `load-response.html`; the rule lives in `app.css`.
2. The deload table renders the same as before at both viewports and themes.
3. Tests pass.

## 3. Checked and left alone

- **Load calculation itself:** `Rolling.window`, `perWeek` and `differencePct` produce consistent values
  (573,4 acute, 274,3 average week, +109 %); `/load`, `/today`, `/race`, `/race/prep` agree. Only the snapshot
  display/capture of the chronic fact is wrong (AUD-23).
- **Race predictions:** the same 3:05:43 appears on the race page, preparation page, plan and dashboard; no
  rounding regression from the AUD-16 follow-up was found.
- **Patterns, deviations, recovery, physiology, calendar and plan:** rendered pages had no broken layout text,
  no `NaN`/`null`/`undefined` values and no ISO dates in visible text; Dutch number notation and thousands dots
  were used consistently on the checked pages. Duplicate `th:style` percentage bindings are deliberate dynamic
  bar sizing, not static inline CSS.
- **Deliberate limitations** from `docs/improvement-plan.md` (GAP-EF/terrain pacing, temperature, GPX course
  profile, critical-speed gate, long race extrapolation, moving a session, snapshots/replay, multi-user launch)
  were respected and not re-proposed.
