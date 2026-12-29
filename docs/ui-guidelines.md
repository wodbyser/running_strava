# UI Guidelines (owner feedback, binding for every phase)

Written 2026-10-30 after the owner's review of Phase 3 (Prestaties) and Phase 2 (Herstel). The first builds of both pages were
correct in their numbers but hard to read: long tables, internal jargon, ISO dates, no visible evolution, no explanation of
difficult terms. The owner had to ask for a full redesign. Build new pages like this from the start.

Revised 2026-12-12: the owner's most important requirement for the whole frontend is that it looks and feels
**professional and premium**. Sections 10 to 13 turn that into rules; the plan behind it is `docs/archive/improvement-plan.md`
chapter 3 (3.2 navigation, 3.3 charts, 3.4 consistency, 3.6 UX details, 3.7 performance).

Reference implementations: `templates/dashboard.html` (conclusion first, tiles with a sparkline, one period choice),
`templates/performance.html`, `templates/recovery.html`, `templates/performance-run.html`, shared pieces in
`templates/fragments.html` and the single stylesheet `static/css/app.css` (design tokens, components and responsive
rules; there is no inline CSS in the templates).

## 1. The core rule

A page must tell the user **at a glance** what is happening and whether it is going well. Numbers alone are not enough.
For every section ask: "Can the owner see in 5 seconds what this means and how it evolves?" If not, redesign it.

Premium is the second test: "Does this look like it was made by one careful team?" Premium here means precision and
restraint (the same component, spacing, wording and behaviour everywhere), not decoration, gradients or more features.

## 2. Structure of a page

Every page follows the same order:

1. **Page head**: title, one line of context and on the right the page's own controls in one row (period, view
   switcher, week stepper). "Vraag AI" is a quiet ghost link with an icon, last in that row, and only on a page that has
   its own prompt route (Vandaag, Week, Volgende training, a training's Beoordeling). Pages without one show nothing: the
   prompt for the whole history is Profielmenu → AI-analyse. Navigation to sibling pages belongs in the tabs, not in
   header buttons.
2. **Conclusion**: one card with the verdict in one sentence and why (`fragments :: conclusion`, or
   `fragments :: trendConclusion` on the long analysis pages). The conclusion is always the first card; on Herstel
   `fragments :: recoveryHero` wraps the same `conclusion` with the component spectra.
3. **Key numbers**: three to five tiles (`fragments :: tile` inside `.tiles`, or `.stat-grid` where a tile has no
   sparkline).
4. **Trend over time**: the chart(s).
5. **Underlying analyses**: the sections, in the owner's order below.
6. **Details and method**, always last and in this order: "Welke gegevens tellen mee?", "Wat de app niet weet"
   (`fragments :: limits`), "Begrippen" (`fragments :: glossary`, anchor `#term-<key>`).

**Jump links** (`.toc`) on long pages, in the same order as the sections. On a page with a day or period choice
between the tabs and the conclusion, that choice sits in a `.filter-bar--flat` strip, not in its own card.

**Every section has the same shape:**

- a title, a badge for the kind of number (`gemeten`, `berekend`, `app-schatting`) and a `?` when the title is a hard term;
- one **lead sentence** in plain Dutch: what you see and what "good" looks like ("Hoe dichter bij 100 %, hoe beter");
- **summary tiles** or comparison cards with the key numbers;
- a **chart** that shows the evolution;
- the detailed **table folded away** (`<details class="more">`, "Toon als tabel" / "Toon alle runs");
- an optional `<details class="explain">` "Meer uitleg" with method details and caveats.

**"Wat de app niet weet"** has one title, one form and one place: the `fragments :: limits` card, just above the
glossary. Page-specific tables or paragraphs go in its `extra` fragment. Every page that touches this section uses
that fragment, so the old names ("Wat de app niet belooft", "Wat de app hier niet kon beoordelen", "Wat de app niet
ziet", "Niet te beoordelen") no longer exist in a template.

**Empty states** use `fragments :: emptyState`: one title, one sentence about what is missing and one action. They
never point to "het Dashboard" for syncing; synchronising lives in Instellingen → Gegevens (3.1).

### Order of the sections (owner's ranking)

After the conclusion, the sections are grouped per subject, most important first: what you can measure about your
condition and speed, then whether you hold it, then how you train, then the extras, and only then the explanation of
the data and the glossary.

- **Prestaties**: Conditietrend (conclusion) · Rustig en intervallen per maand · Efficiëntie · Kritische snelheid ·
  Intervallen (incl. hartslagherstel) · Drift · Duurzaamheid · Lange runs · Hartslagzones · Intensiteit · Regelmaat ·
  Loopvermogen · Welke runs tellen mee · Recente runs · Begrippen. The four cards of the conclusion (EF, kritische
  snelheid, drift, duurzaamheid) come back in that same order, so "Details" always jumps downwards.
- **Belasting**: conclusion · Welke training past vandaag? · Belasting over tijd · Opbouw per week · Afwisseling ·
  Belasting en herstel · Vermoeidheidssignalen · Herstelverwachting · Fitheid-vermoeidheidsmodel · Welke activiteiten
  tellen mee? · Begrippen. The model card (with its validation table) is deliberately last of the content cards.
  The card "Welke training past vandaag?" (`fragments :: todayFit`) deliberately appears twice: also at the top of
  **Volgende training**, above the planning form, because that is where the owner looks before choosing a session.
  Change it in the fragment, never in one page only.
- **Wedstrijd**: conclusion · Doelen · Voorspelde tijden · Tempo en schema · Wedstrijdvorm · Wedstrijdweek ·
  Niet gemarkeerde wedstrijden · Welke gegevens tellen mee? · Begrippen. Goals stay right under the conclusion because
  they drive the rest of the page.

## 3. Charts over tables

- Prefer a chart whenever there is a time dimension: line or dot charts for trends, stacked bars for distributions,
  small multiples (`.chart-grid`) for several metrics side by side.
- Give charts **meaning**, not just data:
  - a **reference band or line** (own norm band, a rule of thumb such as 5 % decoupling, the sleep target, 100 % = start);
  - **colour by meaning** (within norm / deviating / strongly deviating), and explain the colours in a legend;
  - highlight the selected day;
  - break lines over long data gaps instead of drawing a straight line across months without data; missing is never
    drawn as zero;
  - tooltips with the full Dutch date and the run name; clickable points that open the run (`RC.link`).
- **Chart styling**, so every chart looks like it belongs to the same app:
  - lines 2 px, no point dots except on hover, the selected point and a deviating point (ring);
  - no vertical grid lines, quiet horizontal ones (`RC.line`); axis titles via `RC.axisTitle`;
  - series told apart by colour **and** shape or dash; dashed = app estimate (section 10);
  - legend under the chart on a phone; fewer ticks via `RC.narrow()`;
  - the same unit and notation for the same quantity everywhere (pace always min/km on a reversed axis, distance in km);
  - a fixed height per chart, so the page never jumps while it loads.
- Tables that stay visible must be short and readable: colour only the cells that deviate, right-align numbers,
  show the Strava run **name** next to every date, and link dates to the detail page.
- Small inline visuals work well: rep bars (taller = faster), sleep stage bar, 7-night bars against the target, range bars.
- Plan 3.3 adds one shared chart builder (`RC.timeChart`); once it exists, new charts use it instead of their own config.

## 4. Language and wording (UI in Dutch)

- Plain Dutch for a runner, not for a statistician. No internal or technical words in the UI:
  "stroomdata" became "detailmetingen", "Runs (eerder tegen recent)" became "9 ervoor, 4 recent" with the date ranges,
  "Verval" became "1,6 % trager", bracket tags such as `[berekend]` became badges.
- **Explain only what is really hard.** Use the `?` popover (`fragments :: help(term)`) with a term from the page's
  glossary (`PerformanceGlossary`, `RecoveryGlossary`, ...). Do not explain easy words (Herstel has few hard words:
  HRV, Body Battery, stress, eigen norm, SD, slaaptekort).
- Every verdict comes with one sentence that says **why** ("Te weinig runs voor een oordeel: minstens 5 per periode nodig,
  nu 9 ervoor en 4 recent").
- **When data is missing, say why**, do not show rows of dashes. Example: zone 3 and zone 4+ had no EF comparison because
  steady runs are easy runs by definition; the page now says that. Hide columns that are empty for every row
  (for example temperature) and mention once that they were hidden.
- Keep the project's caution rules: no medical claims, "verband, geen oorzaak", higher or lower is not good or bad on
  recovery data. Colours on recovery mean "distance from your own norm", not good or bad.

### Voice

- Sentence case for every title, tab, button and label ("Pijn loggen", not "Pijn Loggen").
- A button says what happens, verb first: "Opslaan", "Pijn loggen", "Nieuwe trainingen syncen". Never "OK" or "Verzenden".
- An action keeps its name through the flow: the button "Opslaan" gives the message "Opgeslagen ...".
- Errors say what happened and what to do, in the app's voice, without apology or technical terms ("Strava geeft even
  geen data meer: limiet bereikt. Probeer het na 15:15 opnieuw."). No stack traces, no HTTP codes.
- No filler ("Hier zie je ...", "Welkom bij ..."), no exclamation marks, no emoji.

### One name per thing

The same function has the same name in the navigation, the page title, tabs, buttons, messages and AI prompts. When you
touch a page, use these names:

| Use | Not |
|---|---|
| Vandaag | Dashboard (in the UI) |
| Week, Plan bewerken | Weekadvies, Weekplanning (as two different things) |
| Wedstrijd · Voorbereiding · Voorspelling en pacing · Terugblik | Wedstrijdvoorbereiding next to Voorbereiding |
| Training, with tabs Overzicht · Analyse · Beoordeling | Prestatie-analyse, Training beoordelen |
| Klachten (pijn loggen is the action) | Pijn en klachten next to Klachten |
| Profiel en zones | Profiel and Fysiologie as two pages |
| Afwijkende trainingen | Verklaringen |
| Vraag AI | AI-prompt, Vraag uitleg aan AI, AI-analyse (for the page button) |

## 5. Dates and numbers

- Never show ISO dates (`2026-10-26`) in the UI. Use `PerfDates` on the server: `26 okt 2026`, `vrijdag 30 oktober
  2026`, `okt 2026`, `week van 20 apr 2026`, ranges `3 okt – 30 okt 2026`. In the browser every date comes from
  `static/js/dates.js` (`RCDate.format`, used by `RC.fullDate`, `RC.monthYear`, `RC.monthLong`, `RC.dateFull`,
  `RC.shortDate`), always with a four-digit year (`okt 2026`, not `okt 26`). No `toLocaleDateString` in a template.
- **Dutch number notation**: decimal comma, dot for thousands, a space before the unit: `12,4 km`, `1.840 hm`,
  `5:12 /km`, `+3,5 %`. The code is not consistent yet (some pages format with `Locale.ROOT` and a dot); a page you touch
  moves to the comma. Machine values (form fields, JSON, URLs) keep the dot.
- Round sensibly; show units; prefer intuitive units (EF as "meter per hartslag" instead of 0.0209).
- Numbers that sit in a column or a tile use tabular figures (`font-variant-numeric: tabular-nums`), so they do not
  shift when the value changes.

## 6. Every period is adjustable

There are two kinds of period. Keep them apart.

- **The period you look at** (which weeks a page or chart shows): the shared `fragments :: rangeFilter` (4 weken ·
  3 maanden · 6 maanden · 1 jaar · alles · eigen periode), once per page, in the page head. The same options on every
  page; do not build another period picker.
- **The windows a calculation uses** (28 days of norm, 90 days of baseline, ...): `fragments :: windowForm(keys, anchor)`
  with a settings object (`PerformanceWindows`, `RecoveryWindowSettings`): label, unit, min, max, default per key. They
  must stay changeable **with the current value as the default**, but sit with their section, folded away
  ("Instellingen voor deze berekening"), not in the reader's path.
- Changing one period keeps all other choices (hidden fields), links keep them too, and a "Alle periodes terug naar
  standaard" link appears when anything differs from the default. Texts follow the chosen value.
- Minimum data counts must scale with the window (70 % rule), and the service must load enough history.

## 7. Before you report: look at it

- **Open every page you changed in a real browser with real data** and look at the screenshots: at 1280 px and at
  375 px, in light **and** dark. Headless Chrome works:
  `google-chrome --headless=new --window-size=1280,6000 --virtual-time-budget=4000 --screenshot=out.png <url>`.
- Run a second instance on another port so the owner's app keeps running:
  `./gradlew :runner:bootRun --args='--server.port=8091 --strava.sync.cron=- --garmin.sync.cron=- --strava.sync.startup.enabled=false --garmin.sync.startup.enabled=false'`.
  Never stop the owner's app on 8080. Stop your instance with a pattern that cannot match your own shell command
  (for example `pkill -f "server.port=809[1]"` in a command that does not itself contain `8091`).
- Check the data behind a chart before trusting its shape (Phase 3: big gaps in the EF chart were missing stream
  downloads, not a training gap; fixed with "Detaildata aanvullen", now in Instellingen → Gegevens).
- The premium checklist, every time:
  - nothing jumps while the page loads; no empty card while data loads;
  - every number has its unit, Dutch notation and no ISO date;
  - one primary button per screen; the same component looks the same as on other pages;
  - keyboard focus visible on every control; tap targets 44 px on a phone;
  - empty, loading and error states checked, not only the happy path;
  - nothing cut off or overlapping at 375 px.
- HTML pitfalls seen: `<details>` inside `<p>` breaks the paragraph (use `<div>`); SpEL `map[k]` with a bare variable is a
  literal key (use `map.get(k)`); `th:replace` runs before `th:if` on the same element (wrap it).

## 8. Working with the owner

- When a rule or classification changes behaviour, first **show the impact on real data** (the list of runs that change)
  and ask for permission. Example: the hilly auto-lap rule for interval detection.
- Explain proposals in short, concrete, plain language. If the owner writes Dutch, answer in Dutch.
- Do not over-explain in the UI and do not add features the owner did not ask for; do polish what you touch.

## 9. Navigation

The target structure is `docs/archive/improvement-plan.md` 3.2: three levels, each with one fixed component.

1. **Section** (topbar): Vandaag · Planning · Trainingen · Analyse · Wedstrijd, plus one profile menu on the right
   (Profiel en zones, AI-analyse, Instellingen, Gebruikers for the owner, theme, Afmelden). No dropdown menus. On a
   phone the five sections are a fixed bar at the bottom.
2. **Tab** (a tab bar under the page title): sibling pages within a section, each with its own URL.
3. **View** (`.seg` in the page head or a card head): variants within one subject, such as Dag · Week · Maand on Herstel
   or Belasting · Reactie op training.

Never deeper than three levels, never tabs inside tabs, and every page has exactly one place in the table of 3.2.
Tabs respect `@tenantCaps.available(path)`; a tab never leads to `/unavailable`. The current section and tab are always
visible, also on deep pages such as one training.

A new page goes into the table in `frontend/Navigation.kt` (section, tab) and is rendered by one fragment:
`fragments :: tabs(section, active)`; never type the links per template. A deep page that belongs to a section gets its
own rule there, so the active section and tab stay right (`/activity/…`, `/performance/run/…`, `/next-training`).

## 10. Styling

- One stylesheet: `runner/src/main/resources/static/css/app.css`. Templates never carry a `<style>` block or a `style`
  attribute (except a computed position, such as a marker on a spectrum).
- Use the tokens at the top of that file (`--ink`, `--muted`, `--accent`, `--sp-*`, `--fs-*`, `--radius`, `--shadow*`)
  instead of hard-coded values. A value that is not a token yet becomes a token first.
- **Light and dark are both first-class, light is the default.** `static/js/theme.js` sets `data-theme` on `<html>`
  before the stylesheet loads (stored choice, otherwise the operating system, and light when it has no preference) and
  the profile menu (Licht · Donker · Systeem) switches it. The dark palette is the `html[data-theme="dark"]` token block; new components must use
  tokens, and a literal light colour needs a dark override next to the other `Dark theme: components with a literal
  light colour` rules.
- Charts keep their configs in the light palette (`RC.s1`, `RC.line`, `RC.ink`, ...). `RC.themeChart()` maps those
  values onto the active theme at creation and on every switch, so a new chart gets dark mode for free; a colour
  function must read `RC.css('--token')` so it follows the theme when the chart is redrawn.
- Solid = measured or computed, dashed = app estimate. That rule lives in the components (`.badge-est`, `.stat.is-est`,
  dashed borders on uncertain results); do not invent a second visual language.
- Actions: `.btn-primary` for the one thing you want the user to do, `.btn-secondary` for alternatives, `.btn-ghost` for
  quiet links. Never two primary buttons on one screen.
- Switching between views of the same page is a `.seg` segmented control with `aria-current="page"` on the active
  option, not a row of buttons.
- Long pages: `.toc` is one scrolling row of jump links, sticky under the topbar, and `layout.html` marks the section you
  are reading. Do not turn it back into a wall of pills. Only the topbar and the `.toc` are sticky; never a third layer.
- The standing safety text ("Geen medische beoordeling…") is a quiet `.disclaimer` line, not a `.callout`: yellow with
  a dashed edge means "app estimate" and is kept for that. At most one `.callout` per card.
- Folded content (`details.explain`, `details.more`, `details.picker`) shows a turning chevron from the stylesheet; do
  not add your own arrow to the summary text.
- Lists: the **vergelijkbare runs** list on the run analysis page scrolls inside a fixed-height box
  (`<div class="table-wrap scroll-list" data-scroll>`), so the reader can scan all candidates in one gesture. Other long
  lists use the client-side pager: `<div class="table-wrap" data-paginate="50">` (the value is the default page size).
  Rows that open a page get `class="row-click" data-href="…"` and keep a real link in the name cell.

## 11. Visual identity (premium)

Keep the identity the app has; apply it with more precision. Do not restyle the app per page.

- **Typography.** Barlow for text, Barlow Condensed for titles, tile values and big numbers (times, paces, distances),
  monospace only for prompts and code. Use only the `--fs-*` scale: page title, card title, tile value, body, meta. No
  loose `font-size` in a component. Weights 400, 500 and 600 (700 only in the condensed face for a hero number).
- **Rhythm.** All spacing from `--sp-*`. The same gap between cards, between a card head and its content, and between
  sections on every page. One card style (`--radius`, `--shadow`, hairline border); no cards inside cards.
- **Colour with a job.** `--accent` only for the primary action, links and the active navigation. Status colours
  (`--ok`, `--warn`, `--bad`, `--est`) only for status, always with a word or icon next to them, never colour alone.
  Chart series from the fixed `--s-*` set. No gradients, no new colours for one page.
- **Calm.** One conclusion, one primary action, explanations folded away. If something does not help the conclusion,
  it goes to "Details". White space is part of the design; do not fill it.
- **Icons.** One line-icon set with the stroke of the brand mark, inline SVG with `aria-hidden="true"` and a text label
  next to it (or an `aria-label` when there is no room). No emoji, no icon fonts.
- **Motion.** Only where it explains something: a turning chevron, the moving tab indicator, a panel sliding in, chart
  animation on first draw. 150 to 250 ms, ease-out, and nothing at all under `prefers-reduced-motion`.

## 12. States: empty, loading, error

Every component is designed in all its states, not only with data.

- **Empty**: `.empty-state` with what is missing, why, and one action ("Nog geen trainingen. Koppel Strava in
  Instellingen." with a button to that page). Syncing lives in Instellingen → Gegevens, not on the dashboard; do not
  send people to "het Dashboard" to sync.
- **Not enough data**: say how much is needed and how much there is (section 4), in the place of the chart, at the
  chart's height.
- **Loading**: long server work (sync, backfill, Garmin) uses the shared spinner overlay in `layout.html`. Content that
  loads inside a page (a panel, a chart from a `/…/data` route) shows a skeleton in the shape of the content. Never an
  empty card, never a spinner that hides content already on screen.
- **Error**: a flash message or an inline message in the voice of section 4; the page stays usable. A page that is not
  available for this user's data source shows the shared `unavailable` panel, never a broken page.

## 13. Accessibility

- Visible focus on every control (`--focus`); never `outline: none` without a replacement.
- Contrast at least WCAG AA for text in light and dark; muted text included.
- Every chart has a text alternative: the conclusion above it, and the folded table under it.
- Every form field has a visible label; hints as `.field-hint`, not as placeholder only.
- Information never depends on hover alone: a badge or `?` opens on tap as well. The badges `gemeten`, `berekend` and
  `app-schatting` are `fragments :: badge(css, text, meaning)`, which is a `details.help.help-badge` — the same panel
  as the `?`, never a `title` tooltip.
- A status is never colour alone: the word is next to it (`fragments :: toneWord`, a flash icon plus its `sr-only`
  label, the `!` in the recovery day table with its legend).

## 14. On a phone (≤ 640px)

The owner also reads the pages on a phone, so these rules are as binding as the ones above; they live in the
`@media (max-width: 640px)` block of `app.css`.

- **Tap targets**: 44px for buttons, `.back-link`, `.check`, `.flash-close`, `.row-action`, `.toc a` and the summaries of
  `details.explain`/`details.more`/`details.race-row`. Two cases stay at 36px, because a taller box would pull a block of
  text apart: links in a table cell, and inline links inside `.note`/`.note-xs`/`.page-meta`.
- **Meta text is never 11px on a phone**: `--fs-2xs` is 12px there (badges, `th`, stacked-table labels).
- **Tiles** sit in a 2 × 2 grid; blocks stack in the same order as on desktop.
- **Secondary facts** (`.facts`) sit in two columns, because the values are short; `.facts-sm` keeps its own layout.
- **Wide tables** scroll sideways inside `.table-wrap`; `layout.html` adds the "Veeg opzij om alle kolommen te zien."
  hint, but only when the table really is wider than the screen. Dates and labels in a first column get
  `class="nowrap"` in the template; there is no blanket rule, because user text (a goal title) must still wrap. A
  generic `table.rows` loop marks its own first cell: `th:classappend="${s.index == 0} ? 'nowrap' : ''"`, and only where
  that first cell is a date or a short label (not a "Soort training" text).
- **Charts** never scroll sideways: fewer ticks, short axis labels, legend underneath.
- Short pages keep the footer at the bottom (`body` is a flex column, `main.container` grows).
- Never fix a small screen by shrinking text: adjust the layout instead (stack the tile, fold the table, shorten the
  label).
