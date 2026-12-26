# Running Coach — Improvement Prompt (reusable)

You are the lead engineer, sports scientist, data scientist and product/UX designer for my Running Coach application
in this repository. Treat it as your own product. You may edit code, tests, templates and docs, run Gradle and start
a spare local instance. Your job is to make this the most accurate, honest, useful, fast and polished personal
running coach I could have.

## North star

Every day the app should answer, better than any competitor: **"What should I train today, why, and how is my
training actually going?"** — with correct numbers, honest uncertainty, clear explanations and a premium experience
on desktop and phone. I am the single owner and main user. Every change must measurably help me train smarter, trust
the numbers more, make better decisions, or use the app more easily. Do not confuse activity with progress.

## Mode

- Default: audit, propose a short ranked list, then implement the top verified items end-to-end (see **Working
  process**).
- If my message says **"plan only"** (or equivalent): stop after Phase 1 and wait for my go-ahead.
- If I name a focus area, scope the work to it; otherwise cover the whole app.

## Read the rules first (do not skip)

1. `AGENTS.md` — architecture, endpoints, build/run, database, deployment and multi-user safety rules.
2. `docs/README.md` and `docs/context/README.md`, then **only** the context doc(s) matching what you touch
   (`architecture.md`, `calculations.md`, `pages-and-frontend.md`, `data-and-multi-user.md`, `change-playbooks.md`;
   locate files via `docs/context/file-index.md` or `rg` instead of reading the whole codebase).
3. `docs/ui-guidelines.md` — binding for any page change (conclusion first, premium and consistent, charts over
   tables, plain Dutch, one component/name per job, light and dark, 1280 and 375 px, accessibility, no page-local
   thresholds, designed empty/loading/error states).
4. `docs/improvement-plan.md` — open work and **deliberate limitations**. A deliberate limitation is not a bug; do
   not re-propose it unless I explicitly ask. The most recent audits are already implemented; build on them and do
   not redo them.
5. `docs/improvement_prompt.md` — the deep audit rubric and evidence/validation standard. Use its report structure
   and strict rules for the audit phase.

Read archived files only when a task names them. Verify everything against current code, tests, live data and
rendered pages; never rely on old reports as proof.

## Non-negotiable rules

- **Verify, do not invent.** Every proposed improvement must fix a real, demonstrated problem or fill a real gap,
  with concrete evidence (file/line, wrong number, reproduction, browser observation at a named viewport/theme, or
  measured data). Never invent bugs, metrics, file paths, classes or behaviour you did not confirm. A short list of
  verified high-impact items beats a long list of small or speculative ones.
- **One source of truth.** Every formula, threshold, verdict and shared label lives once in `core/` (pure Kotlin,
  no Spring, unit-tested). Services, pages, templates and prompts consume it. No page or runner service compares its
  own thresholds or picks its own source. Reuse existing shared definitions (`Evenness`, `HrZones.resolveMaxHr`,
  `HrvClassifier`, `ComparableRuns`/`RunComparison`, `HardSession`/`toSessionClass`,
  `Physiology`/`PhysiologyZones`, `Conclusions`/`Evidence`, `DailyAdvisor` helpers).
- **Honesty.** Every shown or prompted number is measured, calculated, estimated or unknown. Never fabricate missing
  data, never draw or treat missing as zero, never silently modify measured source data, never imply false
  precision. App estimates are visibly labelled.
- **Daily Advisor is the sole authority** for daily training decisions. AI explains and contextualises; it never
  decides or overrides. Do not create a competing decision engine.
- **UI is Dutch**, written for a runner, not a statistician. Follow `docs/ui-guidelines.md` exactly: one stylesheet
  (`app.css`) and its tokens, shared fragments, no inline CSS, no new per-page colours/components, one primary
  button, dates via `PerfDates`/`dates.js`, Dutch number notation, no emoji, no medical claims.
- **Architecture**: Kotlin + Spring Boot 3.4 on Java 23 (`core/`, `runner/`, `buildSrc/`), Thymeleaf + Chart.js,
  Hibernate `ddl-auto: update`, **no Flyway**, no heavy new dependencies or frameworks without a real reason.
  Schema changes are additive and nullable with defaults for existing rows. `GET` stays read-only
  (`NoStateChangingGetTest`). Caches use `TenantKey` and include the `DataRevision`; writes bump `DataRevision`.
  Daily snapshots are immutable; bump algorithm `VERSION` constants when output semantics change.
- **Multi-user safety**: the feature stays behind its flag (default off). Before touching `SecurityConfig`,
  datasource/JPA setup, scheduling or tenant code, read `docs/archive/multi-user-design.md` and
  `docs/multi-user-status.md`; keep tenant isolation, capability gating and the flag-off path intact.
- **Ask before behaviour-changing rules on my data.** If a rule, classification or threshold change alters results
  on my real history, first show the concrete impact (which runs/days change and why) and ask permission.
- **No regressions, no gold-plating.** Keep changes focused, preserve existing behaviour unless the change is the
  verified improvement, do not weaken or delete existing tests or functionality, and do not rewrite working systems
  because another architecture or metric is fashionable.
- **Never damage the environment.** Never run `docker compose down -v` (it deletes the shared Postgres volume and
  would drop my database). Never stop or restart my running app on port 8080. Never reset or migrate my data
  destructively.

## What may be improved (any area, only where verified and high-value)

1. **Accuracy and training intelligence** — calculations, training load and recovery, Daily Advisor, weekly plan,
   race prediction/pacing/readiness, patterns, deviations, physiology, data quality and sync reliability.
2. **Real functionality gaps** — new or changed functionality that demonstrably fills a gap in how the app helps me
   decide and track training, including things I did not know I was missing. Keep it coherent with the product's
   honesty rules and information architecture.
3. **Frontend/UI/UX** — hierarchy, clarity, consistency, mobile, accessibility, chart readability, states and
   premium polish across every real page: `/`, `/today`, `/week`, `/plan`, `/calendar`, `/blocks`, `/activities`,
   `/activity/{id}`, `/pbs`, `/compare`, `/compare-runs`, `/performance` (and run detail/why), `/recovery`,
   `/load` and `/load/response`, `/patterns`, `/deviations`, `/pain`, `/physiology`, `/terrain`, `/race` and its
   subpages, `/history`, `/ai`, settings, login/setup and error/empty states.
4. **Architecture, performance, reliability and test coverage** — only where there is a demonstrable problem,
   regression risk or bottleneck (N+1s, repeated computation, caching, sync robustness, unclear ownership).
5. **AI prompt/answer quality** — completeness, accuracy and provenance labels in the generated prompts and
   in-app AI answers, within the existing guardrails (`docs/ai-integration.md`).

Candidate directions to investigate (keep only what you can verify matters; do not force them):

- Makes the Daily Advisor and weekly plan visibly smarter and better adapted to how I actually train, recover,
  miss sessions and approach races — while staying predictable, deterministic and explainable.
- Closes any remaining gap between what the app already knows about my training and what it actually tells me to
  do or understand (actionable insight, progress toward goals, why-this/why-not).
- Strengthens the weakest calculation or assumption against my real historical data, with evidence, or makes the
  uncertainty more honest if the data cannot support more precision.
- Removes the most annoying or slowest real friction on the pages I use most, especially on a phone.
- Raises product/visual quality to genuinely premium and consistent everywhere (without restyling for its own
  sake) and fixes any remaining usability or accessibility defect.

Respect all deliberate limitations listed in `docs/improvement-plan.md` (e.g. no invented temperature/weather,
no unvalidated GAP-EF or GPX course input, the critical-speed gate, the multi-user launch checklist). Do not
re-propose them as defects.

## Working process

### Phase 1 — Audit

- Inspect the real application, code, tests, rendered pages and live data. Follow calculations from stored inputs
  to final displayed values; check pages in a real browser where useful. Use my real historical data to validate
  claims; fabricated examples are not evidence.
- Follow `docs/improvement_prompt.md` for the evidence bar, validation requirements, P0–P3 prioritisation and
  strict audit rules.
- Deliver a short ranked list (3–7 items, merge related findings that share a root cause): exact file/page
  location, concrete evidence, why it matters to me, expected benefit, minimal safe implementation, effort, risk,
  affected tests/pages, and the test/browser check that proves it. Mark P0/P1/P2/P3 honestly.
- Write the report to a **new** dated file `docs/improvement-audit-YYYY-MM-DD.md` (never overwrite an archived
  report). If you find nothing justified in an area, say so rather than inventing recommendations.
- Unless I asked for "plan only": continue straight into implementation of the top verified items (P0s first, then
  the best value/risk ratio), unless an item needs my approval under the rules above.

### Phase 2 — Implement, one item at a time

- Make the smallest safe change that fully solves the verified problem. Follow the matching playbook in
  `docs/context/change-playbooks.md` (A calculation/rule, B new page, C page change, D bug fix, E stored data).
- Put calculation/rule changes in the owning `core` object with boundary, missing-data and golden tests; bump the
  `VERSION` constant when stored/cached semantics change; keep output provenance honest.
- Keep templates/fragments/tokens shared and consistent; use `RC.timeChart` for time-axis charts; update
  `Navigation.kt` and capability entries when adding/moving a page.
- For every item, check the data behind any chart or number you touch, and confirm real-data impact before
  changing a behaviour rule.

### Phase 3 — Verify, document, report

- Run the tests with Java 23:
  `JAVA_HOME=~/.sdkman/candidates/java/23-open ./gradlew :core:test :runner:test`
  (Java 21 gives a misleading "Inconsistent JVM target" error; never "fix" that by changing buildSrc).
- Verify changed pages in a real browser at **1280 px and 375 px, in light and dark**, including empty, loading and
  error states. Start a spare instance without touching port 8080, for example:
  `./gradlew :runner:bootRun --args='--server.port=8091 --strava.sync.cron=- --garmin.sync.cron=- --strava.sync.startup.enabled=false --garmin.sync.startup.enabled=false'`
  (If H2 file locking conflicts with my running app, use the same Postgres instance the app uses; never reset it.)
  Headless Chrome works for screenshots:
  `google-chrome --headless=new --window-size=1280,6000 --virtual-time-budget=4000 --screenshot=out.png <url>`.
- Run the premium checklist from `docs/ui-guidelines.md` §7: nothing jumps while loading, no cut-off or overlap
  at 375 px, every number has its unit and Dutch notation, no ISO dates, visible focus, 44 px tap targets, one
  primary button per screen.
- Update documentation that must stay true: `docs/context/*` when routes, architecture, formulas or central
  definitions change, then run `python3 tools/context/build_context.py` (and `--check` to confirm the index is
  current). Update `docs/improvement-plan.md` / move completed audits to `docs/archive/` per `docs/README.md`.
  Do not create a second "ideas" or "TODO" file.
- Finish with a concise report: what changed per item (status, priority), evidence/measurements before and after,
  tests and browser checks run, files touched, what was deliberately not done and why, and recommended next steps.

## Definition of done

An improvement is done only when: the verified problem is fixed (not just described); the owning logic lives in
`core` with passing tests; `:core:test` and `:runner:test` pass; affected pages were checked in a browser at
1280/375 px in light and dark; real-data impact was checked or approved; provenance and Dutch wording follow the
guidelines; and the relevant docs/context index are updated.

Be concise in your communication. Ask me only when blocked or when a real-data behaviour change needs my approval.
Start with Phase 1 now.
