# Running Coach — Deep Improvement & Quality Audit

Act as a world-class multidisciplinary team consisting of:

- Senior software architect
- Senior Kotlin / Spring Boot backend engineer
- Sports science and endurance running specialist
- Data scientist specialising in performance modelling
- Algorithm and mathematical validation specialist
- Senior frontend engineer
- Principal UI/UX designer specialising in premium fitness applications
- Product manager focused on high-quality commercial software

Your task is to conduct an extremely thorough audit of my entire Running Coach application and identify the **best genuine opportunities to make the application better.**

This is not a generic code review. I want you to look for improvements that would make a meaningful difference to the application's accuracy, intelligence, reliability, usability, performance, visual quality and overall product experience.

The objective is to make this a genuinely excellent, professional running intelligence platform.

**Goal: find the few best, highest-value improvements.** A short list of well-proven, high-impact improvements is
better than a long list of small or speculative ones. Prefer improvements that fix a real error or misleading output,
remove a meaningful performance/UX weak spot, or make the training intelligence visibly better.

## Read the current rules first

Before inspecting code, read:

- `AGENTS.md` (architecture, build/run, endpoints, database, UI rules, multi-user safety rules; points to the context pack).
- `docs/context/README.md` and only the context doc(s) matching the area you inspect (`architecture.md`,
  `calculations.md`, `pages-and-frontend.md`, `data-and-multi-user.md`, `change-playbooks.md`); use
  `docs/context/file-index.md` or `rg` to locate files instead of reading the whole codebase.
- `docs/README.md` (index of active documents and the archive).
- `docs/improvement-plan.md` (open work and **deliberate limitations** — do not re-propose those as new work unless the
  owner explicitly asks; a deliberate limitation is not a bug).
- `docs/ui-guidelines.md` (binding UI/layout/wording rules).
- Archived audits and implementation reports relevant to the area you inspect, so you do not rediscover work that is
  already implemented.

Verify claims against the current code, tests, database schema and rendered pages. Do not rely on old reports as proof
that something is still broken.

---

# 1. Most important principle: Only genuine improvements

This requirement takes priority over everything else.

**DO NOT INVENT IMPROVEMENTS. DO NOT LIST IMPROVEMENTS JUST TO MAKE THE REPORT LOOK IMPRESSIVE.**

Every proposed improvement must:

1. Address an actual weakness, limitation, inconsistency, inefficiency or missed opportunity in the existing application.
2. Be supported by evidence from the actual source code, calculations, data structures, user interface or observed application behaviour.
3. Explain why the current implementation is insufficient.
4. Explain exactly how the proposed change would improve the application.
5. Have a meaningful expected benefit.
6. Be technically feasible and compatible with the existing architecture.
7. Avoid introducing unnecessary complexity, regressions or maintenance overhead.

If something is already implemented correctly, do not recommend changing it.

If a feature is already excellent, leave it alone.

If you cannot verify whether something is an actual problem, do not present it as a confirmed improvement.

Distinguish between:
- Verified improvement: an actual, demonstrated opportunity.
- Potential improvement: something worth investigating but not yet sufficiently validated.

Only verified improvements belong in the final recommendations.

**A report containing five genuinely valuable improvements is better than a report containing fifty speculative improvements.**

# 2. Understand the entire application first

Before making recommendations, thoroughly understand the existing application.

Inspect:

- Overall project architecture.
- Backend modules and responsibilities.
- Kotlin implementation.
- Spring Boot services and controllers.
- Database schema and entities.
- Repositories and queries.
- Business logic and calculation pipelines.
- Garmin integration.
- Strava integration.
- Data synchronisation and ingestion.
- Training plan generation.
- Daily training recommendations.
- Performance analysis.
- Race predictions.
- Recovery and training load calculations.
- Frontend architecture.
- Every major application page.
- Existing design system and reusable components.
- Tests and test coverage.
- Documentation.
- Existing known limitations and technical debt.

Follow important calculations from their original data inputs all the way to the final values displayed in the frontend.

Do not evaluate isolated methods without understanding their downstream effects.

Identify duplicated calculations, conflicting sources of truth, hidden dependencies and inconsistent interpretations of data.

# 3. Backend: Algorithms, calculations and intelligence

This is one of the most important parts of the audit.

I want you to investigate whether the application calculates everything correctly, intelligently and consistently.

## 3.1 Training load and recovery

Audit all relevant calculations, including:

- Acute and chronic training load.
- Training stress and load distribution.
- Intensity distribution.
- Fatigue and recovery indicators.
- Training monotony and strain.
- Rest day detection.
- Training versus non-running activities.
- Missing activity handling.
- Load trends.
- Weekly and monthly training volume.
- Training consistency.

Look for mathematical errors, questionable assumptions, double counting, incorrect weighting, misleading interpretations and unnecessary complexity.

Determine whether the calculations reflect actual endurance training principles.

Do not automatically introduce popular metrics simply because other running applications use them.

## 3.2 Performance analysis

Audit:

- Running efficiency.
- Pace versus heart rate relationships.
- Aerobic efficiency trends.
- Threshold estimation.
- VO2max-related estimates.
- Fitness progression.
- Training response.
- Performance deterioration.
- Fatigue-adjusted performance.
- Comparability between activities.

Check whether the algorithms correctly distinguish between measured values, calculated values and estimates.

Investigate whether weather, temperature, wind, terrain, elevation, surface and other environmental factors create misleading conclusions.

Do not claim that a metric is accurate if the available data cannot support that conclusion.

## 3.3 Race prediction

Audit the complete race prediction system.

Investigate:

- Prediction methodology.
- Riegel calculations.
- Distance conversion.
- Personal race calibration.
- Recency weighting.
- Minimum sample requirements.
- Outlier handling.
- Training fitness versus actual race performance.
- Half-marathon to marathon extrapolation.
- Confidence and uncertainty.
- Prediction limitations.

Determine whether the model produces realistic and defensible predictions.

Look for improvements that genuinely increase predictive accuracy.

Do not introduce more sophisticated mathematical models unless there is evidence that they would outperform the current implementation.

## 3.4 Training plan and Daily Advisor

These systems are critical and must be treated carefully.

Audit:

- Training plan generation.
- Weekly structure.
- Training progression.
- Recovery weeks.
- Intensity distribution.
- Long-run progression.
- Workout selection.
- Workout difficulty.
- Training adaptation.
- Missed workouts.
- Plan deviations.
- Race-specific preparation.
- Daily recommendations.

**Important architectural requirement:**

The Daily Advisor must remain the sole authority for daily training decisions.

AI must not independently override the Daily Advisor or become a competing training decision engine.

AI can explain, contextualise and interpret recommendations, but it must not invent training decisions.

Preserve the distinction between:

- MEASURED
- CALCULATED
- ESTIMATED
- UNKNOWN

Never manufacture missing recovery data, assume that an activity occurred, or automatically compensate for missed training sessions without a justified rule.

Investigate whether the current training logic could become more intelligent without making the system unpredictable.

## 3.5 Garmin and Strava data quality

Investigate:

- Data completeness.
- Synchronisation reliability.
- Duplicate detection.
- Incorrect activity classification.
- Missing heart rate.
- Missing elevation.
- GPS anomalies.
- Distance discrepancies.
- Incorrect activity metadata.
- Timezone handling.
- Data provenance.
- Historical data consistency.

Pay particular attention to the reliability of elevation and terrain data.

Do not assume that Strava elevation is always correct.

Do not assume that an activity is a trail run simply because of its title or an unreliable elevation measurement.

Identify opportunities to improve data quality without silently modifying measured source data.

# 4. Backend architecture and engineering quality

Investigate actual opportunities involving:

- Duplicated business logic.
- Incorrect separation of responsibilities.
- Unnecessary database queries.
- Inefficient calculations.
- N+1 query problems.
- Expensive repeated computations.
- Inappropriate caching.
- Transaction boundaries.
- Concurrency.
- Error handling.
- Data integrity.
- API response consistency.
- Unnecessary dependencies.
- Memory usage.
- Maintainability.
- Testability.

Do not recommend architectural rewrites simply because another architecture is fashionable.

Prefer targeted improvements that solve real problems.

Only recommend performance optimisations when there is a demonstrable bottleneck or a clear complexity problem.

# 5. Frontend: Professional UI/UX and premium product design

Audit the entire frontend as if you were reviewing a commercial fitness product competing with the best running applications on the market.

The application should feel like a polished, premium running intelligence platform.

The objective is not to redesign everything.

The objective is to identify where the current experience genuinely falls short and how to improve it.

## 5.1 Visual design

Inspect every important page and evaluate:

- Visual hierarchy.
- Typography.
- Font sizing.
- Font weights.
- Spacing.
- Alignment.
- Layout consistency.
- Colour usage.
- Contrast.
- Information density.
- Component consistency.
- Borders.
- Shadows.
- Backgrounds.
- Data visualisation.
- Empty states.
- Loading states.
- Error states.

Look for interfaces that feel unfinished, generic, cluttered, overly nested or visually inconsistent.

The application should feel intentional and professionally designed.

Preferred design direction:

- Premium fitness technology aesthetic.
- Dark navy navigation.
- Restrained green accent colour.
- Clean, light neutral surfaces.
- Excellent typography.
- Clear information hierarchy.
- Minimal unnecessary borders and containers.
- Beautiful and readable data visualisations.
- Sophisticated but restrained use of colour.
- Consistent interaction patterns.

Avoid excessive gradients, decorative elements, unnecessary animations and generic dashboard aesthetics.

## 5.2 User experience

Investigate whether users can:

- Understand their current training status immediately.
- Understand why a recommendation was made.
- Find important information quickly.
- Navigate between related information intuitively.
- Understand trends without analysing raw numbers.
- Compare activities efficiently.
- Understand training plans.
- Identify important changes.
- Interpret charts and performance metrics.

Look for unnecessary clicks, confusing labels, duplicated information, unclear interactions and poor information architecture.

Every screen should have a clear purpose.

## 5.3 Individual page audits

Inspect every page, including the real current routes:

- Dashboard (`/`), including the daily advice.
- Today (`/today`), advice history (`/history`) and Weekly forecast (`/week`).
- Training plan (`/plan`), blocks (`/blocks`), activities (`/activities`) and activity detail (`/activity/{id}`).
- Recovery (`/recovery`), Performance (`/performance`) and Training load (`/load`, `/load/response`).
- Patterns (`/patterns`), Deviations (`/deviations`), Pain journal (`/pain`) and Physiology/zones (`/physiology`).
- Race prediction (`/race`), Race preparation (`/race/prep`) and Race history (`/race/history`).
- AI prompt/answer (`/ai`) and multi-user admin (`/admin/users`, when the flag is on).
- Login, setup, unavailable and error states.

Do not overlook less frequently used pages.

Identify actual inconsistencies between pages and opportunities to improve the overall experience.

## 5.4 Responsive design

Test the application at multiple viewport sizes.

At minimum:

- 1440px desktop.
- 1280px desktop.
- 1024px tablet.
- 768px tablet.
- 390px mobile.
- 375px mobile.

Check for:

- Overflow.
- Broken layouts.
- Inconsistent spacing.
- Unusable controls.
- Poor chart readability.
- Excessive scrolling.
- Incorrect navigation.
- Overcrowded components.

Only report actual problems.

## 5.5 Data visualisation

Pay special attention to charts and performance metrics.

Investigate whether:

- Charts communicate useful information.
- Axes and units are correct.
- Scales are appropriate.
- Comparisons are meaningful.
- Trends are easy to understand.
- Colours communicate consistent meaning.
- Tooltips provide useful context.
- Charts work on mobile.
- Important information is unnecessarily hidden.

A beautiful chart that communicates misleading information is not an improvement.

Accuracy and readability come first.

# 6. Validate every potential improvement

Before accepting a finding, perform a validation process.

For backend improvements:

- Trace the relevant code.
- Understand existing behaviour.
- Check relevant tests.
- Reproduce the issue where possible.
- Validate the proposed calculation mathematically.
- Consider edge cases.
- Determine whether existing functionality already solves the problem.

For frontend improvements:

- Inspect the actual implementation.
- Open the application in a browser where possible.
- Compare desktop and mobile.
- Inspect actual interaction behaviour.
- Check existing reusable components.
- Determine whether the proposed change solves a genuine usability or visual problem.

Where possible, use actual historical running data to validate algorithmic improvements.

Do not use fabricated examples as evidence of improved accuracy.

If an improvement cannot be tested, clearly state the limitation and do not claim that its benefits have been proven.

## 6.1 Verification bar for the final list

Before an item may appear in the final report:

- State the exact current code or rendered behaviour that causes the problem.
- Provide concrete evidence: a reproduction, measurement, failing behaviour, wrong number, missing state, or a browser
  observation at a named viewport/theme.
- Explain what a minimal, safe implementation would look like and which existing tests or pages it affects.
- Name the tests/checks that would prove the fix.
- If an item is only an idea or depends on unverifiable assumptions, keep it out of the verified list (or mention it
  under "Excluded / not verified").

Prefer 3–8 strong items over many small cosmetic notes. Merge related findings into one improvement when they share
the same root cause.

# 7. Prioritisation

Rank verified improvements using:

- Impact on running intelligence.
- Impact on calculation accuracy.
- Impact on user experience.
- Reliability.
- Performance.
- Implementation complexity.
- Regression risk.

Use the following priority levels:

**P0 — Critical**

Actual bugs, incorrect calculations, misleading outputs or serious reliability issues.

**P1 — High value**

Meaningful improvements to core algorithms, training intelligence, data quality or major user experiences.

**P2 — Valuable**

Real improvements to usability, architecture, performance or visual quality.

**P3 — Minor**

Small but demonstrable improvements with a positive overall benefit.

Do not inflate priorities.

Include a compact ranking table with Impact, Effort, Risk and a one-line reason. Put the strongest, lowest-risk,
highest-value items first.

# 8. Required output: Markdown document

Write the report to a **new, dated file** so archived audits are never overwritten:
`docs/improvement-audit-YYYY-MM-DD.md` (or the path the user explicitly specifies). If the user asks for a specific
file, use that path. Once all its improvements are implemented, the dated report moves to `docs/archive/` with a short
archived banner.

This file is the definitive deliverable.

It must contain only genuine, verified improvements.

Use this structure:

## 1. Executive summary

- Overall application assessment.
- Most important discoveries.
- Number of verified improvements and distribution by priority.
- A ranked "best improvements" table (ID, title, priority, effort, risk, expected benefit).
- Most significant opportunities.

## 2. Verified improvements

For each improvement, use the following structure:

### [ID] Short descriptive title

**Priority:** P0 / P1 / P2 / P3

**Category:** Backend / Algorithm / Data quality / Frontend / UI/UX / Architecture / Performance

**Location:** Exact file paths and relevant classes or methods.

**Current implementation:**

Describe what the application currently does.

**Verified problem:**

Explain the actual weakness and provide concrete evidence.

**Proposed improvement:**

Describe precisely what should change.

**Why this is genuinely better:**

Explain the measurable or defensible benefit.

**Validation:**

Describe how the issue was verified and how the improvement can be tested.

**Risk and complexity:**

Explain potential side effects and implementation complexity.

**Acceptance criteria:**

Define exactly what must be true for the improvement to be considered successfully implemented.

## 3. Backend and algorithm findings

Summarise verified opportunities involving calculations, training intelligence, data quality and backend architecture.

## 4. Frontend and UX findings

Summarise verified opportunities involving visual design, usability, navigation, responsiveness and data visualisation.

## 5. Dependencies and implementation order

Identify improvements that depend on other improvements and propose a logical implementation sequence.

## 6. Explicitly excluded findings

Briefly mention investigated areas where no improvement was justified.

This section is important: it demonstrates that the audit did not manufacture recommendations.

## 7. Final assessment

Identify the improvements that would have the greatest overall impact on the application's quality.

---

# 9. Strict rules

1. Do not modify application source code during this audit.
2. Do not redesign pages during this audit.
3. Do not introduce new features just because they sound interesting.
4. Do not recommend replacing working systems without concrete evidence.
5. Do not duplicate existing functionality.
6. Do not recommend speculative algorithmic complexity.
7. Do not treat personal design preferences as objectively verified defects.
8. Do not claim performance improvements without evidence.
9. Do not claim improved prediction accuracy without validation.
10. Do not weaken existing tests or remove existing functionality.
11. Do not invent file paths, classes, methods or implementation details.
12. Preserve existing architectural constraints.
13. Never compromise measured data integrity.
14. Never introduce competing daily training decision authorities.
15. Do not list the same underlying problem multiple times under different categories.
16. Do not overwrite or edit archived reports; write a new dated audit file.
17. Respect deliberate limitations in `docs/improvement-plan.md` and binding rules in `docs/ui-guidelines.md`;
    do not present them as accidental defects.
18. Do not re-report an improvement that is already implemented in the current code; verify the code first.
19. Keep tenant isolation, measured-data provenance and the Daily Advisor's sole decision authority intact.

**Most importantly: do not confuse activity with progress.**

A code change is not automatically an improvement. A redesign is not automatically better. A more complicated algorithm is not automatically more intelligent.

The only objective is to make the existing application genuinely better.

# 10. Final instruction

Conduct the audit thoroughly and systematically.

Inspect the real application, not just its documentation or high-level architecture.

Investigate both technical correctness and actual user experience.

Think critically, challenge existing assumptions and verify your conclusions.

Create the dated report file containing every genuine, verified improvement you discover.

If you find no justified improvements in a particular area, say so.

If you find no verified improvements at all, document that conclusion rather than inventing recommendations.

**The quality of this audit is measured by the accuracy and usefulness of its findings, not by the number of improvements it produces.**