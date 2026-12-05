# Improvement proposals: calculations, conclusions and UI/UX

> **Archived 2026-12-05.** Historical background, not the active list. Current improvements: [`docs/improvement-plan.md`](../improvement-plan.md).

> **Status: background reference, not the active list.** The active improvements and the source of truth are in [`improvement-plan.md`](../improvement-plan.md). Read this file only when a specific item in that plan needs the detailed analysis (file references, line numbers, formulas). Do not read it for an overview of open work.

> Korte, Nederlandstalige versie met prioriteiten per punt: [`verbeterpunten.md`](verbeterpunten.md).
> Dit bestand blijft de technische versie met bestanden en regelnummers.

Review date: 29 Nov 2026. Scope: how the app calculates things, which conclusions it draws, and how the frontend presents them.
Security, deployment and multi-user plumbing are out of scope.

## Overall verdict

The codebase is well above average. It has walk-forward validation, a frozen prediction log, robust (median/MAD) baselines,
permutation tests, honest "app-schatting" labels and no single magic score. The formulas themselves are correct (EF pooling,
Banister TRIMP, Riegel, Minetti GAP, Karvonen).

The weak spots are **statistical**, not arithmetic:

1. A few thresholds fire on normal days, so the app says "afwijkend" too often.
2. Small samples are judged with rules meant for large samples, so verdicts are too confident.
3. Missing data is sometimes treated as zero or rest.
4. The same thing is computed in two ways on two pages, so the user can see two different answers.

In the UI, the main gap is that there is no single "what should I do today" answer on the Dashboard.

### Urgency scale

| Level | Meaning |
|---|---|
| **Critical** | Wrong number or wrong advice in normal use. None found. |
| **High** | A conclusion the user sees is often wrong or overconfident, or a binding UI rule is broken. Fix soon. |
| **Medium** | Biased or inconsistent in some situations, or a clear UX friction. Plan it. |
| **Low** | Polish, consistency, code quality. Do when touching the file. |

---

## Top 10 (start here)

| # | Change | Area | Urgency |
|---|---|---|---|
| 1 | Max HR estimate is just the single highest value for 5–19 runs (one strap spike sets all zones) | Zones | High |
| 2 | Chronic load divides by 28 even when only 20 days are known, which creates fake load spikes | Load | High |
| 3 | Missing data days are treated as rest days, which creates fake "rustweken" and breaks | Load | High |
| 4 | "Afwijkend" fires on about 1 in 3 normal mornings (thresholds at 1 SD across 4 metrics) | Recovery | High |
| 5 | Sleep and Body Battery count "above norm" as a warning | Recovery | High |
| 6 | HRV uses the Garmin range on one page and your own norm on another, so the same morning gets two verdicts | Recovery | High |
| 7 | "Duidelijkste bevindingen" picks the top 3 out of about 60 uncorrected tests (false discoveries) | Reaction to training | High |
| 8 | Race prediction: no recency weighting, fixed Riegel 1.06, double-counted anchors, overconfident marathon range | Race | High |
| 9 | Dashboard has no conclusion or "today" card at the top | UI | High |
| 10 | Chart month labels show `okt 26` (reads as 26 October) | UI | High (one-line fix) |

---

## 1. Performance and Strava analysis (`core/.../strava/analysis`, `PerformanceService`, `CoachService`)

### 1.1 Max HR estimate equals the maximum for 5–19 runs (High)
- **Where:** `Models.kt:220-226` (`estimateMaxHr`).
- **Now:** `ceil(0.95 × n)` equals `n` for every n < 20, so the "95th percentile" is the highest value. The doc says it is there to ignore strap spikes, but for most windows it does not.
- **Why it matters:** max HR drives the zones, the 85 % "hard effort" gate, EF groups, race anchors and TRIMP. One spike shifts all of them.
- **Fix:** for n < 20, use the second-highest value (or the mean of the top 2–3) and mark it "voorlopig". Add a test with one outlier.

### 1.2 GAP-corrected EF is computed but not used for the verdict (High)
- **Where:** `PerformanceService.kt:211-214` computes `efGap`. `EfIndex.kt:92` evaluates raw `ef`.
- **Why:** on mixed terrain, the trend mostly measures how hilly the period was, not your fitness.
- **Fix:** base the verdict on `efGap` when the run has a grade stream, and fall back to raw EF with a caveat.

### 1.3 Period comparison uses another population than the performance page (High)
- **Where:** `PeriodComparisonService.kt:166-171`.
- **Now:** this page has no hilly-run exclusion (the performance page drops runs above 15 m/km) and no temperature cap (`EfIndex` caps when temperatures differ by more than 8 °C).
- **Fix:** share one "comparable easy run" definition between both pages.

### 1.4 Verdict test too loose for small samples (High)
- **Where:** `Models.kt:94-99` (`abs(diff) < 2 * se`), `performance/Common.kt:92-95`.
- **Now:** z = 2 with n = 5 per period. The correct Welch t value is about 2.8 (n = 5) or 4.3 (n = 3 interval sessions). The performance page also shows about 9 verdicts at once without correction, so about one of them can look "significant" by chance.
- **Fix:** use the Welch t critical value with Satterthwaite df, or raise the minimum to about 8 sessions before saying IMPROVED/DECLINED (below that: "indicatie").

### 1.5 Critical speed fit gate does not discriminate (High)
- **Where:** `Power.kt:92, 171` (R² ≥ 0.98 on distance vs time).
- **Why:** distance vs time over 1–10 km almost always gives R² ≥ 0.98. Taking the fastest effort per distance in 90 days also biases CS upwards. The walk-forward error is computed (`Power.kt:191-203`) but does not gate anything.
- **Fix:** gate on the walk-forward error (for example a median error ≤ 3 %), and show it with the CS value.
- **Status:** implemented 5 Dec 2026 (see `improvement-plan.md` 1.8): the median walk-forward error must be ≤ 3 % on at least 3 earlier efforts, and unreliable fits no longer reach the race prediction or the fitness indicator.

### 1.6 Two different "evenness" definitions (High)
- **Where:** `TrainingAssessment.kt:436-443` (max − min of all lap paces, warm-up included, 8 %/15 %) vs `SteadyAndDrift.kt:120,128` (CV of 5-minute blocks after the warm-up, 10 %).
- **Why:** the same run can be "let op" on the rating page and "stabiel" on the performance page.
- **Fix:** use the CV of post-warm-up blocks everywhere.

### 1.7 Interval consistency uses the range, which grows with rep count (High)
- **Where:** `TrainingAssessment.kt:318-332`.
- **Why:** 8 reps are judged more harshly than 3 equally consistent reps. GPS noise on 400 m reps is also close to the 3 % band.
- **Fix:** use the CV of rep speeds (as `IntervalPerformance` already does), and show "onzeker" below 5 reps.

### 1.8 Halves-based tones on runs with 2–3 laps (High)
- **Where:** `TrainingAssessment.kt:489-522`.
- **Why:** with one lap per half, "fade" is single-lap noise, but it can still produce a red tone.
- **Fix:** require at least 4 laps or 20 minutes in the block, otherwise `UNKNOWN`.

### 1.9 Medium items

| Item | Where | Fix |
|---|---|---|
| "Laatste 7 dagen" includes the judged run, the 28-day baseline does not | `TrainingAssessment.kt:580-586` | Exclude it, or label it "incl. deze training" |
| Race pacing tone ignores hills | `TrainingAssessment.kt:468-481` | `UNKNOWN` on hilly races, or use GAP |
| Durability baseline is minute 10–20, when HR is still settling | `Durability.kt:30-54` | Use 20–30 min as the baseline, or fit a slope |
| Interval fade compares only the first and last rep, even on ladders | `Intervals.kt:156` | Use a slope over equal reps, and return null for ladders |
| HR recovery endpoint is in the last 15 s (HR lag) | `Intervals.kt:60-70` | Take the peak over the last 30 s; label it a proxy |
| Hard-effort gate uses whole-run average HR at 85 % of estimated max | `Models.kt:184` | Use Garmin lactate threshold HR when available (it is already read) |
| Missing temperature silently removes the heat cap | `Comparable.kt`, `EfIndex.kt:95` | Show "warmte: onbekend" |
| `coverage` is called HR coverage but counts walking/stops | `CleanRun.kt:33, 80` | Compute real HR coverage; fix the message |
| Tie thresholds of 1 pp for decoupling and evenness are below run-to-run noise | `RunComparison.kt:104-110` | Raise to about 2.5–3 pp |
| Stream best effort silently wins over Strava's own value | `BestEffortService.kt:94-96` | Warn when they differ by more than 2 % |
| Weekly km divided by weeks since the first run, not by the window | `CoachService.kt:147` | Divide by complete weeks in the window |
| Training rating uses max HR at the training date, other pages use today | `TrainingAssessment.kt:233` | Pick one, document it, and test it |

### 1.10 Low items
- Zero-speed activity gives an `Infinity` pace (`TrainingAssessment.kt:281`).
- The longest-gap metric ignores the gap to the window edges (`Comparable.kt:186`).
- Durability `startMinute` uses valid time, not elapsed time (`Durability.kt:39`).
- The fitness indicator picks the EF stratum with the most runs; say which one it picked (`PerformanceService.kt:376`).

---

## 2. Training load (`core/.../load`, `LoadService`, `LoadPage`, `LoadResponsePage`)

### 2.1 Chronic average treats unknown days as zero (High)
- **Where:** `Load.kt:238-243` (`Rolling.window`).
- **Now:** the window accepts 70 % known days but divides by all 28. With 20 of 28 known days, the "average week" is about 28 % too low. The acute 7-day window must be complete, so the "X % boven je gemiddelde week" figure gets inflated by data gaps.
- **Fix:** `sumKnown / knownDays × 7`, and show "op basis van N van 28 dagen". The code comment "one missing day barely moves the average" is not true for 6–8 missing days.

### 2.2 Missing data is read as rest (High)
- **Where:** `Load.kt:186-191, 275`; `Effects.kt:39-50, 262-283`.
- **Now:** a day without a session is `0.0`, and a session without HR is dropped and then counts as 0 in the EWMA. A sync gap or a forgotten watch becomes a "rustweek" or "onderbreking", and fitness drops in the model.
- **Fix:** label each day as rest, load or unknown (the Garmin daily row shows whether the watch was worn). Keep unknown days out of the EWMA, the deload detector and the break detector.

### 2.3 "Duidelijkste bevindingen" is a winner's-curse selection (High)
- **Where:** `LoadResponsePage.kt:62, 72-101`; `Response.kt:55-59`.
- **Now:** about 60 cells (class × metric × morning) plus other analyses are each tested at 95 %. The top 3 by an ad-hoc weight (`abs(z)*sqrt(n)`, fixed 5.0/4.0) become the headline. About 3 false "duidelijk verschil" results are expected by chance alone.
- **Fix:** apply a Benjamini-Hochberg or Holm correction across the family. Show only survivors as findings, and the rest as "verkennend". Rank by effect size with n. The lag analysis already uses the right pattern (a max-|r| permutation threshold); reuse it.

### 2.4 "Back within norm after N mornings" is concluded from absence of evidence (High)
- **Where:** `Response.kt:182-192`, used by `Signals.kt:131-166`.
- **Why:** with n = 8–10 the bootstrap interval almost always includes zero, so "terug binnen je norm" mostly means "too little data". This also feeds a readiness counter-signal.
- **Fix:** use an equivalence test (TOST, ±0.5 SD), require n ≥ 15, and otherwise show "onvoldoende data". Give the k = 1 case its own label.

### 2.5 Block effect has regression to the mean built in (High)
- **Where:** `Effects.kt:181-197`.
- **Now:** the outcome `EF(next) − EF(this)` contains `−EF(this)`, so any variable linked to the current EF level looks linked to the change. Three classes are tested without correction, and a "confounded" flag still shows "duidelijk verband".
- **Fix:** model `EF(next)` with `EF(this)` as a covariate (partial correlation + permutation), correct across the three classes, and say nothing when confounded.

### 2.6 Medium items

| Item | Where | Fix |
|---|---|---|
| Acute window is part of the chronic window (coupled ratio) | `LoadService.kt:353-355` | Use EWMA or a non-overlapping baseline (days 8–35) |
| Own band at ±1 SD flags about a third of weeks; "laag" counts as a flag | `Load.kt:290-301`, `LoadPage.kt:120` | ±1.5–2 SD, and never count LOW as a warning |
| "Load above your P90" is true 10 % of the time by construction, yet it counts as a fatigue signal | `Signals.kt:26, 69-70` | Treat it as context, not as a signal. The text says "wekelijks" but the code uses a rolling 7 days |
| Lag analysis: permutation blocks (4 wk) are as short as the window overlap | `Effects.kt:328-375` | Use blocks of 8+ weeks or a stationary bootstrap |
| Long easy runs become "hard" via the 90th percentile, other sports included | `Load.kt:213-225` | Percentile on run TRIMP only, never for LONG |
| Rest-day effect is a 2-morning difference confounded by the day before | `Response.kt:243-249` | Use the norm-based deviation like the other analyses |
| Easy runs in the 5-morning follow-up window are not controlled | `Response.kt:129-145` | Stratify or exclude them, and say so |
| Deload compared with the (heavier) week before; median of 3 weeks shown as evidence | `Effects.kt:39-75` | Label it "anekdotisch" below about 8 deloads |
| The current, still open break counts as a detraining episode | `Effects.kt:262-310` | Only use ended episodes |
| Forecast error sample overstated (overlapping horizons) | `Model.kt:199-222` | Count effective samples, and use intervals per horizon |
| TRIMP from average HR underestimates interval sessions; sex factor fixed at 1.92 | `Load.kt:14, 112-121` | Use a stream-based fallback, and make `b` a setting |
| Load max HR = observed maximum (same spike issue as 1.1) | `LoadService.kt:203-206` | Use a robust max |
| Wording such as "gevolgd door", "sterker dan toeval" | `LoadResponsePage.kt:276-283` | "Samen voorkomend"; put "verband, geen oorzaak" next to each claim |
| Garmin-only users never get tempo/interval classes, with no message | `GarminActivityProjection.kt:54-56` | Show the limitation, or use Garmin laps |

### 2.7 Low items
- The EF signal threshold of −3 % is not derived from your own EF spread (`Signals.kt:56-68`).
- Frequency analysis threshold `rho >= 0.6` is arbitrary (`Effects.kt:235`).
- The fitness-fatigue inputs are collinear. Report their correlation (`Model.kt:47-131`); the hide-unless-validated gate is good.

---

## 3. Recovery (`core/.../garmin/recovery`, `RecoveryService`)

### 3.1 Base rate of "afwijkend" is about 1 in 3 normal mornings (High)
- **Where:** `Signals.kt:225-227`, `Baseline.kt:84-91` (|z| ≥ 1 = deviating, ≥ 2 = strong).
- **Why:** with 4 components, chance alone gives P(≥ 2 deviating) ≈ 31 % and P(any strong) ≈ 12 %. A warning that fires every third day gets ignored.
- **Fix:** deviating at 1.5 SD and strong at 2.5 SD (or 2 of 4 at ≥ 1.5 SD). Optionally show "dit gebeurt normaal X % van de ochtenden".

### 3.2 "More than normal" counts as a deviation for sleep and Body Battery (High)
- **Where:** `Signals.kt:225`, `Analyses.kt:173-175` (default `BOTH_SIDES`).
- **Why:** only resting HR is one-sided. A long night or a high Body Battery adds to "afwijkend".
- **Fix:** one-sided (low only) for sleep and Body Battery. Decide HRV explicitly, and update `RecoveryText`.

### 3.3 HRV judged by two rules (High)
- **Where:** readiness uses the Garmin balanced range (`Recovery.kt:55-78`). The timeline, response and fatigue analyses use the own 28-day norm (`Signals.kt:215-230`).
- **Why:** the same morning is "binnen" on Herstel and "afwijkend" on Belasting.
- **Fix:** one function for the HRV deviation, called everywhere.

### 3.4 Medium / low items

| Item | Where | Fix | Urgency |
|---|---|---|---|
| A 7- or 30-day median is compared with single-day SD | `Baseline.kt:154`, `Period.kt:140` | Use SD/√n, or say explicitly what it compares | Medium |
| Time zone hard-coded to Europe/Brussels | `LoadService.kt:544`, `RecoveryService.kt:81`, `GarminActivityProjection.kt` | Take it from the user/activity (needed for multi-user) | Medium |
| Mapping the Garmin range to "±1 SD" is an assumption | `Recovery.kt:229-241` | Say "aanname" in the text | Low |
| HRV not log-transformed (skewed, low tail over-sensitive) | `Analyses.kt:28-36` | Build the norm on ln(HRV), display in ms | Low |
| Matcher external ID check uses `contains` | `GarminActivityMatcher.kt:117` | Use equality | Low |

---

## 4. Race prediction, pacing and readiness (`core/.../race`, `RaceService`, `RacePage`, `RaceText`)

### 4.1 Prediction model (High)
| Problem | Where | Fix |
|---|---|---|
| Fixed Riegel exponent 1.06. From a 20:00 5 km the marathon is 3:11 at 1.06 but 3:38 at 1.12 | `Models.kt:120` | Fit a personal exponent from ≥ 5 races; otherwise show the 1.06–1.12 range for long targets |
| A 170-day-old anchor counts as much as last week | `Race.kt:121-148` | Weighted median, `w = exp(−age/42 d)`, plus weights per kind (race > best effort > hard run) |
| Best effort = fastest in window (optimistic), segments inside long runs are not all-out | `Race.kt:131-136` | Lower weight for segments, or use the median of the top-k |
| Whole "hard runs" (≥ 85 % HRmax) are used as all-out anchors | `Race.kt:138-145` | Use them only as a cross-check, unless walk-forward proves they help |
| The same race counts twice (RACE + BEST_EFFORT), mixing moving and elapsed time | `Race.kt:127-136` | One anchor per run, and one time base |
| The marathon needs anchors ≥ 16.9 km; 2 anchors are enough to predict | `Models.kt:121-123` | Require 3+ anchors for ≥ 21 km, and show the count on the tile |
| The cap ignores the 0.4–2.5 ratio gate, so a recent marathon can cap the 5 km prediction | `Race.kt:199-203` | Apply the same ratio gate (verified in code) |
| Accuracy range pooled over all distances; with n = 5 it is really min–max | `Accuracy.kt:58-67` | Per distance band; show n; "onbekend" for the marathon until enough data |
| Retro-applied accuracy reads like the app's track record | `Accuracy.kt:40-55`, `RacePage.kt:173` | Lead with the frozen log; label the retro measure "met de huidige regels, achteraf" |
| "In je geschiedenis gebeurde zo'n verbetering in X van Y periodes" uses overlapping windows of the prediction itself | `Plan.kt:162-168` | Non-overlapping windows, "in je eigen voorspelling", show n, or remove it |

### 4.2 Medium items
- The upper end of the range is not adjusted after the cap (`Race.kt:189`).
- The prediction log mixes algorithm versions (`PredictionLog.kt:57-70`); group by `algorithmVersion`.
- "Which method was closer" is decided on 2–4 races with no age limit on the baseline (`Accuracy.kt:48-69`).
- The even-pace plan ignores your own split history (`Plan.kt:66`); offer a split based on your median when there are enough races.
- No course elevation or heat in the plan; at least warn for a hilly goal course.
- The specificity check of "20 minutes at goal pace in 6 weeks" is the same for 5 km and the marathon (`Readiness.kt:65`); scale it with distance.
- The readiness trend threshold of 1 % is smaller than the prediction error (`Readiness.kt:37`); derive it from your own error.
- Goal/result matching at ±10 % is loose (`Race.kt:27`); use about ±2 % for result matching.
- Hilly training runs feed best-effort anchors (`Race.kt:124`); exclude them, or grade-adjust.
- "Dit is de eerlijkste meting" is shown at n = 1 (`RaceText.kt:21`); require n ≥ 5.
- "Je voorspelling moet nog X % sneller worden" uses "moet" (`RacePage.kt:274`); write "je doel ligt X % onder je voorspelling".

### 4.3 Low items
- "Second half slower" counts any split > 0 %, while the text uses 0.5 % (`Plan.kt:39` vs `History.kt:83`).
- Candidate regexes lack word boundaries ("Crossfit" matches "cross"), `4'30` pace notes count as an official time, and `HARD_HR = 170` is absolute (`Candidates.kt:9-12`).
- Taper Spearman with p-values from 6 races; mark it "verkennend" (`History.kt:24-31`).
- The 7:30 sleep target is hard-coded in the text but configurable in code (`RacePage.kt:291`).
- Max HR for historical HARD_RUN classification uses future data, a small leak (`RaceService.kt:181`).
- Hard-coded `0.4..2.5` copies (`RaceService.kt:263, 415`); a no-op `if` (`RacePage.kt:186`).
- 1 km anchors can never be used (no target ≤ 2.5 km); drop them or mark them "niet gebruikt".

### 4.4 AI context (`AiAnalysisService`)
- The context already filters to runs and sorts by date (checked: `AiAnalysisService.kt:68-70`).
- **Medium:** race questions get no race data (marked races, logged prediction and error, anchor count). Add a compact "Wedstrijdgegevens" block.
- **Low:** every run name is sent. Names can contain places or people, so send them only when needed.
- **Low:** `LocalDate.now()` uses the system zone; use the injected clock with Europe/Brussels.

---

## 5. Frontend UI / UX (`templates/`, `app.css`, `layout.html`)

### 5.1 High
| Item | Where | Fix |
|---|---|---|
| **No "Vandaag" conclusion on the Dashboard.** It starts with "Totaaloverzicht". The "what do I do today" answer is spread over Belasting, Volgende training, Herstel and Wedstrijd | `dashboard.html:31-83` | A hero card at the top: the `todayFit` fragment (compact) plus the one-line recovery/load verdict, linking to the detail pages. Totals go below it |
| **Month labels `okt 26`** read as 26 October | `layout.html:177` (`year: '2-digit'`) | `year: 'numeric'` → `okt 2026` (verified) |
| **Topbar has 6 items**, the rule says 4 (Instellingen, Gebruikers) | `layout.html:290-291` | Move them into an account/user menu |
| **Overlapping pages**: weekly volume, EF chart and records on both the Dashboard and the detail pages; fatigue on Belasting and Herstel; 3 compare entries; 3 AI-prompt entries | `layout.html:225-290`, `dashboard.html` | One home per topic; the Dashboard summarises and links. One "Vergelijken" page with modes, one AI page with a picker |
| **Badge explanations only in `title=`** (invisible on phones), and this is the app's core "gemeten / berekend / app-schatting" concept | many templates | Use the existing `help(term)` popover |
| **Chart.js from CDN with no guard or SRI**; the Dashboard throws if it fails to load | `layout.html:14`, `dashboard.html:228+` | Self-host it under `static/js/` (or add `integrity`), and show "grafiek kon niet laden" |

### 5.2 Medium
- **Jargon and English:** "GPS-stream", "too many requests", "lap-data", "Elevatie", "Suffer Score", "Tempo run", "Interval training", "YTD", "load-v1". Use Dutch terms ("hoogtemeters", "rondes", "Dit jaar"). Hide the version ID.
- **One word per concept:** trainingen / runs / activiteiten / sessies are mixed. Decide once and apply it everywhere with a grep pass.
- **Badge vocabulary has grown to 7 variants** (`schatting`, `indicatie`, `app-classificatie`, `automatisch herkend`…). Map them back to the 3 official badges plus one classifier label.
- **Colour-only meaning:** the load legends "Grijsgroen / Oranje / Geel" and "Groen / Geel / Oranje / Donkerrood" are hard to tell apart for colour-blind users. Add the level word in the tooltip, or a pattern.
- **Fake bars for unknown data:** missing values drawn at height 4 or 0.3 read as values (`load.html:245, 289`). Use a hatched outline, or no bar plus a legend line.
- **Dark-mode colour missing:** `#d5dde0` is not mapped in `RC.mapColor` (`load.html:266`).
- **Belasting has 10 charts and 9 cards**, which is slow and long on a phone. Move "Belasting en herstel" and "Vermoeidheidssignalen" to Herstel, or fold them.
- **No loading state** for the slow on-demand pages (`/load`, `/performance`, `/race`); add a top progress line on navigation.
- **Long lead texts** (about 70 words on `load.html:188, 203`, `next-training.html:202`): one sentence, and the rest goes into "Meer uitleg".
- **Weekly-volume drill-down mixes UTC and local dates** (`dashboard.html:364-367`); use `RC.addDays`.
- **Error flashes use `role="status"`** and can show raw English exceptions (`layout.html:300-307`); use `role="alert"` and Dutch messages.
- **Google Fonts from a third party** (privacy/GDPR, no fallback); self-host Barlow.
- **`#term-` links into a closed `<details>`** may not open it (`rate-training-detail.html:196`); open it by script on a hash.
- **Notes from the Volgende training form go into the URL** (`method="get"`), and so into history and logs; use POST.
- **The rate-training detail has no rep chart**; reuse the existing `rep-bars` fragment.
- **`th:utext`** on the runner profile (`coach.html:128`): make sure no Strava text gets in there, or switch to `th:text`.
- **Charts with only an `aria-label`**: add the latest value as text under the chart.

### 5.3 Low
- The error page tells the user to "check the logs"; make it runner-friendly and add a "Probeer opnieuw" link.
- The backfill page does a full reload every 10 s; poll with `fetch` like the Garmin sync does.
- Dashes for missing values in the activity list: "geen meting" or a header tooltip.
- `th` at 11px on desktop, and `.toc a` at an off-scale size; use the tokens.
- Straight quotes in Dutch copy; use typographic quotes.
- Duplicated chart boilerplate in every page; add one `RC.chart(config)` helper.
- `login` / `register` / `setup` repeat the `<head>`; use a small auth-layout fragment.
- "Garmin synchroniseren" is secondary on the Dashboard but primary on Herstel; pick one.
- Missing `?` popovers for EF and cadence on the Dashboard.
- The Coach empty state gives Garmin-only users no action.
- The theme toggle changes both `aria-pressed` and the label; use one pattern.

---

## 6. What is already good (keep it)

- Walk-forward validation everywhere it matters (race predictions, the fitness-fatigue model, the recovery forecast). Models stay hidden unless they beat a naive baseline.
- The frozen race prediction log is the honest accuracy measure.
- Robust statistics: median/MAD baselines, 70 % known-days rules, seeded bootstrap and permutation tests, and a lag search corrected for the maximum over lags.
- Correct formulas: pooled EF (Σd / Σbeats), Banister TRIMP, Minetti GAP, Karvonen only with a real resting HR, Riegel within its valid range.
- Careful stream cleaning (GPS jumps, HR dropouts, plausibility caps).
- Honest language, tested in unit tests: "app-schatting", "verband, geen oorzaak", no single score, no injury zones.
- A coherent design system: tokens, dark mode via `RC.themeChart()`, a shared period form, 44 px tap targets, empty states with one action.

## 7. Suggested order of work

1. **Quick wins (under an hour each):** the month label (5.1), max HR for n < 20 (1.1), the chronic-load denominator (2.1), the race cap ratio gate (4.1), one-sided sleep and Body Battery (3.2).
2. **Consistency:** one HRV rule (3.3), one evenness definition (1.6), one comparable-run population (1.3), GAP-EF for verdicts (1.2).
3. **Calibration:** recovery thresholds (3.1), own-band thresholds (2.6), Welch t / minimum n (1.4).
4. **Overclaiming conclusions:** multiple-testing correction (2.3), "back within norm" (2.4), block effect (2.5), race accuracy wording (4.1).
5. **Unknown vs rest days** (2.2), a larger change touching load, effects and the model.
6. **Race model upgrade:** recency weighting, de-duplicated anchors, personal exponent and per-distance ranges (4.1), validated against the frozen log.
7. **UI:** the Dashboard "Vandaag" hero, then the navigation cleanup, then the terminology pass.

Per `docs/ui-guidelines.md` §8: for every change that alters a classification or verdict, first show the impact on real data
(which runs or days change) before switching it on.




1. Mijn belangrijkste functionele verbeteringen
   1.1. Maak ontbrekende data expliciet: rust is niet hetzelfde als onbekend
   Zeer hoge prioriteit
   Algoritme


Dit vind ik misschien wel de belangrijkste verbetering van de volledige applicatie.

Momenteel kan een dag zonder geregistreerde training als rustdag worden beschouwd. Maar er zijn verschillende mogelijkheden:
- Je hebt bewust gerust.
- Je hebt een training gedaan, maar die is niet gesynchroniseerd.
- Je hebt je Garmin niet gedragen.
- De Garmin-data is onvolledig.
- Je hebt een andere sport gedaan.
  Dat zijn statistisch totaal verschillende situaties.

Mijn voorstel: introduceer een expliciete dagstatus.
Status	Betekenis	Effect op berekeningen
REST	Bekende rustdag	Trainingsbelasting = 0
TRAINING	Training geregistreerd	Werkelijke belasting
UNKNOWN	Onvoldoende gegevens	Niet meetellen als nul
OTHER_ACTIVITY	Andere activiteit	Afzonderlijk behandelen
Dit moet doorwerken in:
- Acute en chronische belasting.
- Fitness- en vermoeidheidsmodellen.
- Deloaddetectie.
- Trainingsonderbrekingen.
- Reactie op trainingen.
- Voorspellingen van detraining.
  Ik zou bovendien een datadekking tonen, bijvoorbeeld:
  Datakwaliteit — afgelopen 28 dagen
  24/28
  86% dekking
  24 bekende dagen

4 onbekend
Belastingsanalyse gebaseerd op 24 bekende dagen. Vier dagen zijn niet geïnterpreteerd als rust.
Dit voorkomt dat je app conclusies trekt op basis van informatie die ze eigenlijk niet heeft.

Bron: technische review §2.1 en §2.2. Geplakte tekst (2)(1).txt

1.2. Maak alle statistische definities centraal
Zeer hoge prioriteit
Architectuur + algoritme


Een probleem dat ik in de review meerdere keren terugzie: dezelfde eigenschap wordt op verschillende pagina's anders berekend.

Voorbeelden:
- HRV wordt op Herstel anders beoordeeld dan op Belasting.
- Een gelijkmatige training heeft twee verschillende definities.
- Vergelijkbare trainingen worden niet op alle pagina's op dezelfde manier geselecteerd.
- De ene pagina gebruikt een historische maximale hartslag, de andere de huidige.
  Dit is een probleem dat je niet oplost door de teksten of frontend aan te passen.

Mijn voorstel: één centrale definitie per concept.

Bijvoorbeeld:
interface RunningMetricsService {
fun calculateEfficiency(run: Run): EfficiencyResult
fun calculateEvenness(run: Run): EvennessResult
fun calculateComparableRuns(
runs: List<Run>
): List<Run>
fun classifyHrv(
value: Double,
baseline: HrvBaseline
): HrvClassification
}
De concrete implementatie mag uiteraard anders zijn, maar het principe is belangrijk: pagina's mogen niet zelf opnieuw bepalen wat bijvoorbeeld een afwijkende HRV of gelijkmatige training is.

Ik zou dit ook toepassen op:
- Max HR.
- Trainingsbelasting.
- EF en GAP-EF.
- Herstelclassificaties.
- Wedstrijdankers.
  Het resultaat: één berekening, één betekenis en overal dezelfde conclusie.

Bron: Geplakte tekst (2)(1).txt
Geplakte tekst (2)(1).txt

1.3. Voeg betrouwbaarheid en onzekerheid toe aan conclusies
Zeer hoge prioriteit
Algoritme


Ik vind dit een van de interessantste verbeteringen die je kunt maken.

Je app geeft momenteel op bepaalde plaatsen een conclusie zoals:
- Verbeterd.
- Verslechterd.
- Afwijkend.
- Duidelijk verband.
- Terug binnen je norm.
  Maar die conclusies kunnen gebaseerd zijn op heel weinig observaties.

Een voorbeeld:

Je hebt drie intervaltrainingen in periode A en drie in periode B. De gemiddelde intervalprestatie stijgt met 2%.

Is je conditie verbeterd? Misschien. Maar drie trainingen zijn onvoldoende om dat met zekerheid te stellen.

Ik zou een uniform classificatiesysteem introduceren:
Sterk bewijs
Verbetering aangetoond

Voldoende observaties en een robuust statistisch verschil.
Indicatie
Mogelijke verbetering

Positieve trend, maar nog onvoldoende bewijs.
Onvoldoende data
Geen betrouwbare conclusie

Te weinig metingen of onvoldoende datakwaliteit.
Geen verschil
Geen betekenisvolle verandering aangetoond

De beschikbare data ondersteunt geen duidelijke verandering.
Belangrijk: geen statistisch significant verschil betekent niet automatisch dat er geen verschil bestaat.

Ik zou hiervoor:
- Welch t-test met correcte vrijheidsgraden gebruiken waar de aannames passen.
- Minimale steekproefgroottes hanteren.
- Effectgroottes tonen.
- Multiple-testing-correctie toepassen bij grote groepen analyses.
- Equivalence testing gebruiken wanneer je daadwerkelijk wilt besluiten dat iets terug binnen de norm is.
  Vooral dat laatste vind ik belangrijk. Je mag niet besluiten dat iemand hersteld is enkel omdat je geen afwijking meer kunt aantonen.

Bron: Geplakte tekst (2)(1).txt
Geplakte tekst (2)(1).txt

1.4. Verbeter het wedstrijdvoorspellingsmodel
Hoge prioriteit
Algoritme


Hier zou ik behoorlijk wat werk in investeren.

Je wedstrijdvoorspelling is een van de meest waardevolle onderdelen van een Running Coach. Maar de huidige aanpak heeft een aantal beperkingen.

Ik zou vier zaken veranderen:

1. Recency weighting

Een wedstrijd van vorige week moet meer gewicht krijgen dan een wedstrijd van zes maanden geleden.

Bijvoorbeeld:
\[
w = e^{-age/42}
\]
Hierbij is age het aantal dagen sinds de wedstrijd.

2. Dubbele wedstrijdankers verwijderen

Een wedstrijd mag niet zowel als wedstrijdresultaat als beste segment van dezelfde training meetellen.

3. Persoonlijke Riegel-exponent

Momenteel gebruik je een vaste exponent van 1.06.

Maar iemand die relatief sterk is op korte afstanden heeft een ander uithoudingsprofiel dan iemand die vooral sterk is op lange afstanden.

Ik zou bij voldoende wedstrijdresultaten een persoonlijke exponent fitten. Bij onvoldoende data blijft de standaardrange van 1.06–1.12 behouden.

4. Betere onzekerheidsmarges

Een voorspelling voor 5 km en een voorspelling voor een marathon mogen niet dezelfde foutmarge gebruiken.

Toon bovendien hoeveel bruikbare wedstrijdankers de voorspelling ondersteunen.
Voorbeeld van een verbeterde wedstrijdvoorspelling

Illustratieve waarden, geen berekening uit jouw wedstrijddata.
Geschatte 5 km
19:15
Voorspellingsrange
18:55–19:40
Onderliggende ankers

5
Recentste wedstrijd

12 dagen geleden
Model

Persoonlijk gekalibreerd
Ik zou dit wel pas implementeren wanneer je het via je bestaande walk-forward-validatie kunt aantonen dat het model daadwerkelijk beter voorspelt. Een complexer model is niet automatisch een beter model.

Bron: Geplakte tekst (2)(1).txt
Geplakte tekst (2)(1).txt

1.5. Maak trainingsbelasting persoonlijker
Middel-hoge prioriteit
Algoritme


Je huidige belastingmodel is een nuttige basis, maar ik zou het verder ontwikkelen.

Mijn voorstellen:
- Gebruik een betrouwbaardere max-HR-schatting in plaats van één uitschieter.
- Maak de TRIMP-parameter instelbaar of persoonlijk gekalibreerd.
- Maak onderscheid tussen intervalbelasting en rustige duurbelasting.
- Behandel lange rustige duurlopen niet automatisch als zware trainingen.
- Gebruik een niet-overlappende baseline of EWMA voor de acute versus chronische belasting.
- Maak expliciet dat trainingsbelasting geen rechtstreekse blessurevoorspelling is.
  Een interessante toevoeging zou zijn om trainingsbelasting op te splitsen in:
  Component	Wat meet het?
  Cardiovasculair	Hartslaggebaseerde belasting
  Mechanisch	Afstand, tempo, hoogtemeters en looptijd als benaderingen
  Intensiteit	Tijd in verschillende inspanningszones
  Duur	Totale trainingsduur
  Zo kan de app bijvoorbeeld begrijpen dat twee trainingen met dezelfde TRIMP toch een heel andere belasting kunnen vertegenwoordigen.

Let wel: mechanische belasting kun je niet rechtstreeks uit GPS en hartslag meten. Noem dit dus een schatting.

Bron: Geplakte tekst (2)(1).txt

2. Functionaliteiten die ik daadwerkelijk zou toevoegen
   Dit zijn niet alleen reparaties aan bestaande berekeningen. Dit zijn nieuwe mogelijkheden die de app nuttiger maken.
   2.1. Een intelligente dagelijkse trainingsaanbeveling
   Mijn favoriete nieuwe functionaliteit
   Ik zou dit de centrale functionaliteit van de volledige app maken.

Momenteel heb je verschillende pagina's die afzonderlijk informatie tonen over:
- Belasting.
- Herstel.
- Wedstrijdvoorspelling.
- Volgende training.
- Trainingshistoriek.
  Maar uiteindelijk wil je weten:

Wat moet ik vandaag doen, en waarom?

Ik zou een nieuwe DailyRecommendationService maken die informatie uit deze onderdelen combineert.
Vandaag — woensdag
Training mogelijk
45 min rustig lopen
5:40–6:10/km
Illustratief trainingsadvies
Waarom deze aanbeveling?
- Je recente trainingsbelasting ligt binnen je gebruikelijke bereik.
- Je herstelmetingen geven geen sterke negatieve signalen.
- Je hebt voldoende tijd sinds je laatste intensieve training.
  Alternatief

Bij vermoeidheid: 30 minuten zeer rustig of rust nemen.
De aanbeveling moet rekening houden met:
1. Je trainingsdoel en geplande wedstrijd.
2. Je recente trainingsbelasting.
3. Je herstelmetingen.
4. Je laatste intensieve training.
5. Je trainingsfrequentie en geplande weekstructuur.
6. Eventuele recente trainingsonderbrekingen.
   Ik zou ook een onderscheid maken tussen:
- Geplande training.
- Aanbevolen training.
- Uitgevoerde training.
  Die drie hoeven niet altijd overeen te komen.

Een belangrijk detail: ik zou geen AI-model de trainingsintensiteit laten verzinnen. Laat een deterministische trainingslogica de aanbeveling bepalen. AI kan vervolgens uitleggen waarom die aanbeveling gemaakt wordt.
2.2. Automatische detectie van trainingspatronen
Je hebt al behoorlijk wat historische data. Daar zou ik meer mee doen.

Ik zou automatisch patronen detecteren zoals:
- Je loopt sneller bij dezelfde hartslag.
- Je hartslag ligt hoger bij dezelfde snelheid.
- Je herstelt sneller na intervaltrainingen.
- Je duurloopprestaties verbeteren.
- Je trainingsvolume stijgt zonder overeenkomstige verbetering.
- Je presteert beter na bepaalde rustperiodes.
  Maar ik zou vooral de vergelijkbaarheid bewaken.

Bijvoorbeeld:
Persoonlijke ontwikkeling
+4,2%
Verbetering in loopefficiëntie

Illustratief voorbeeld
Illustratieve ontwikkeling van GAP-gecorrigeerde efficiëntie.
98%100%102%104%106%W1W2W3W4W5W6
Gebaseerd op vergelijkbare rustige trainingen, niet op alle activiteiten.
Je hebt de benodigde basis hiervoor al grotendeels. Het belangrijkste is dat de app niet simpelweg meer statistieken berekent, maar relevante veranderingen ontdekt.
2.3. Een echte trainingsanalyse na iedere training
Je hebt al een trainingsbeoordelingspagina. Ik zou die verder uitbouwen tot een echte automatische analyse.

Na iedere training zou de app bijvoorbeeld deze zaken kunnen analyseren:
Analyse	Voorbeeld
Uitvoering	Hoe goed volgde je het geplande tempo?
Intensiteit	Was de training zwaarder dan gepland?
Intervallen	Hoe consistent waren de herhalingen?
Vermoeidheid	Was er sprake van verval in het tweede gedeelte?
Efficiëntie	Hoe verhoudt EF zich tot vergelijkbare trainingen?
Herstel	Hoe reageerde je lichaam de volgende ochtend?
Een bijzonder nuttige toevoeging zou zijn:

Vergelijk geplande training met uitgevoerde training.

Bijvoorbeeld: gepland waren 6 × 1 km aan 4:00/km, maar je liep gemiddeld 4:08/km. De app kan dan vaststellen of de uitvoering afweek en of de hartslag, pauzes of omstandigheden dat kunnen verklaren.

Dat is nuttiger dan alleen een algemene trainingsscore.
2.4. Persoonlijke trainingszones dynamisch aanpassen
Je max-HR en hartslagzones zijn fundamentele inputs voor veel andere berekeningen.

Ik zou daarom een afzonderlijk onderdeel maken voor je fysiologische parameters:
- Maximale hartslag.
- Rusthartslag.
- Lactaatdrempelhartslag.
- Eventueel kritische snelheid.
- Hartslagzones.
- Tempozones.
  Met per waarde:
- Huidige waarde.
- Bron van de waarde.
- Datum van laatste update.
- Betrouwbaarheid.
- Automatisch geschat of handmatig ingesteld.
  Bijvoorbeeld:
  Parameter	Waarde	Status
  Max HR	199 bpm	Voorlopige schatting
  Rust HR	50 bpm	Persoonlijke baseline
  LTHR	185 bpm	Garmin-meting
  Kritische snelheid	4:00/km	Modelschatting
  Vooral de mogelijkheid om een automatische schatting te overrulen vind ik belangrijk.

Je wilt vermijden dat één foutieve hartslagmeting al je andere analyses beïnvloedt.
3. Frontend UI/UX: wat ik fundamenteel zou veranderen
   Mijn algemene mening: je frontend moet minder een verzameling statistische dashboards zijn en meer een persoonlijke coachinginterface.

Je hebt veel data. De uitdaging is niet om die allemaal te tonen, maar om de juiste informatie op het juiste moment te tonen.
3.1. Dashboard volledig herstructureren
Zeer hoge prioriteit
Frontend


Dit zou mijn eerste frontendwijziging zijn.

Ik zou het Dashboard ongeveer zo opbouwen:
RUNNING COACH
Gesynchroniseerd
Goedemorgen!
Woensdag 2 december · Jouw trainingsstatus
Jouw advies voor vandaag
Groen
Rustige duurloop
45–50 min
Rustig tempo, ontspannen inspanning. Geen intensieve prikkel nodig vandaag.

Waarom? Herstelmetingen zijn normaal en je trainingsbelasting is beheersbaar.
Herstel
Goed
Geen sterke signalen
Belasting
Normaal
Binnen je eigen bereik
Deze week
32,4 km
Totaal gelopen
Conditie
Stabiel
Laatst bevestigde trend
Volgende belangrijke training
Intervaltraining

Vrijdag · 5 × 1 km
RECENTE ACTIVITEITEN
Rustige duurloop
8,2 km
Intervaltraining
10,5 km
Herstelrun
6,1 km
Conceptueel UI-voorbeeld, geen live gegevens.
De belangrijkste ontwerpkeuzes:
1. Eerst een conclusie, dan de onderliggende cijfers.
2. De dagelijkse aanbeveling krijgt de meeste ruimte.
3. Herstel en belasting zijn compact zichtbaar.
4. De volgende training staat onmiddellijk beschikbaar.
5. Detailinformatie blijft op de afzonderlijke pagina's.
   Je bestaande todayFit-fragment lijkt hiervoor al een goede basis te bieden. Je hoeft dus niet alles opnieuw te ontwikkelen. Geplakte tekst (2)(1).txt

3.2. Maak een betere navigatiestructuur
Momenteel heb je volgens de review te veel afzonderlijke navigatie-items en overlappende pagina's.

Ik zou deze structuur gebruiken:
Dashboard
Home
Training
Activiteiten

Prestaties

Training beoordelen

Vergelijken
Herstel & belasting
Belasting

Herstel

Trainingseffecten
Wedstrijden
Voorspellingen

Wedstrijdhistoriek

Wedstrijdplanning
Coach & AI
Account & instellingen
Ik zou vooral de drie vergelijkingspagina's samenbrengen in één pagina met verschillende vergelijkingsmodi.

Hetzelfde geldt voor de verschillende AI-promptpagina's.

Dat vermindert duplicatie en maakt de applicatie veel eenvoudiger te begrijpen.
3.3. Maak grafieken interactiever
Middel-hoge prioriteit
Je hebt veel statistieken. Ik zou de grafieken interactiever maken in plaats van nog meer grafieken toe te voegen.

Concrete verbeteringen:
- Klik op een datapunt om de bijbehorende training te openen.
- Toon de exacte waarde, datum en meeteenheid bij hover.
- Vergelijk huidige periode met vorige periode.
- Laat de gebruiker zelf een referentieperiode kiezen.
- Toon een voortschrijdend gemiddelde naast ruwe waarden.
- Maak ontbrekende data visueel anders dan een waarde van nul.
- Toon betrouwbaarheidsmarges waar die statistisch zinvol zijn.
  Een bijzonder nuttige functie:

Klik op een afwijkend datapunt en ontdek waarom het afwijkend is.

Bijvoorbeeld: je ziet dat je efficiëntie op een bepaalde dag sterk daalt. Je klikt erop en krijgt:
- Welke training het betreft.
- Hoeveel hoogtemeters er waren.
- De temperatuur.
- Gemiddelde hartslag.
- Vergelijking met vergelijkbare trainingen.
- Of de meting voldoende betrouwbaar is.
  Dat maakt de grafieken daadwerkelijk bruikbaar.
  3.4. Maak iedere trainingspagina consistenter
  Ik zou één standaardstructuur voor vrijwel alle detailpagina's gebruiken:
1. Korte conclusie.
2. Belangrijkste cijfers.
3. Trend over tijd.
4. Onderliggende analyses.
5. Details en methodologie.
   Bijvoorbeeld bij Herstel:
- Bovenaan: herstelstatus.
- Daaronder: HRV, rusthartslag, slaap en Body Battery.
- Vervolgens: historische trends.
- Onderaan: gedetailleerde statistische analyses.
  Niet andersom.

De gebruiker hoeft niet eerst tien grafieken te bekijken om te ontdekken wat de applicatie ervan vindt.
3.5. Maak de AI-pagina veel contextbewuster
Je hebt al een AI-functie. Ik zou die niet vervangen, maar veel beter integreren.

Momenteel zou ik vooral de context verbeteren.

Bijvoorbeeld:

Wanneer je vraagt:

"Waarom liep mijn intervaltraining vorige week zo slecht?"

Moet de AI automatisch toegang krijgen tot:
- De specifieke intervaltraining.
- De voorgaande trainingen.
- De trainingsbelasting van de afgelopen weken.
- Herstelmetingen rond die datum.
- Je persoonlijke zones.
- Vergelijkbare intervaltrainingen.
  Daarnaast zou ik op iedere detailpagina een knop toevoegen:

Vraag AI over deze analyse

Zo hoef je niet telkens zelf informatie te verzamelen of uit te leggen waarover je een vraag stelt.

Ook zou ik de AI expliciet laten onderscheiden tussen:
- Gemeten feiten.
- Statistische verbanden.
- Mogelijke verklaringen.
- Speculatie.
  Dat sluit goed aan bij het bestaande principe van je applicatie: geen conclusies presenteren die de data niet ondersteunt.
4. Nog enkele concrete algoritmische verbeteringen
   Naast de grote veranderingen hierboven zou ik deze zaken zeker meenemen.
   Onderdeel	Verbetering	Mijn prioriteit
   Max HR	Robuuste schatting + handmatige override	Hoog
   EF	GAP-gecorrigeerde EF gebruiken voor terreinvergelijkingen	Hoog
   Intervalanalyse	Variatiecoëfficiënt gebruiken in plaats van max-min	Hoog
   Duurzaamheid	Baseline verschuiven van minuut 10–20 naar 20–30	Midden
   Herstel	HRV één centrale classificatiemethode	Hoog
   Herstel	Alleen lagere slaapduur/Body Battery als negatieve afwijking behandelen	Hoog
   Trainingsbelasting	Onbekende dagen onderscheiden van rustdagen	Hoog
   Statistiek	Multiple-testing-correctie	Hoog
   Wedstrijd	Recency weighting	Hoog
   Wedstrijd	Dubbele ankers verwijderen	Hoog
   Wedstrijd	Foutmarges per afstand	Hoog
   Kritische snelheid	Walk-forward-fout gebruiken als kwaliteitsfilter	Midden
   Deze punten komen uit de technische review; de voorgestelde prioriteiten zijn mijn eigen inschatting van hun praktische impact. Geplakte tekst (2)(1).txt
   Geplakte tekst (2)(1).txt
   Geplakte tekst (2)(1).txt

5. Wat zou ik als eerste implementeren?
   Ik zou niet alles tegelijk aanpakken. Sommige wijzigingen beïnvloeden meerdere berekeningen en kunnen daardoor onbedoeld andere conclusies veranderen.

Dit is de volgorde die ik zelf zou gebruiken:
Fase 1 — Betrouwbaarheid
Eerst uitvoeren
- [ ] Max-HR-schatting verbeteren en instelbaar maken.
- [ ] Ontbrekende dagen onderscheiden van rustdagen.
- [ ] HRV-classificatie centraliseren.
- [ ] GAP-EF gebruiken voor relevante prestatievergelijkingen.
- [ ] Eén definitie van gelijkmatigheid gebruiken.
- [ ] Chronic-load-berekening corrigeren.


  Fase 2 — Betere conclusies
- [ ] Betrouwbaarheidsniveaus voor alle belangrijke conclusies.
- [ ] Multiple-testing-correctie.
- [ ] Hersteldetectie verbeteren.
- [ ] Wedstrijdvoorspelling verbeteren.
- [ ] Trainingsbelasting verder personaliseren.


  Fase 3 — Frontend
- [ ] Dashboard herstructureren.
- [ ] Dagelijkse aanbeveling bovenaan plaatsen.
- [ ] Navigatie vereenvoudigen.
- [ ] Vergelijkingspagina's samenvoegen.
- [ ] Grafieken interactiever maken.
- [ ] Terminologie en badges uniformiseren.


  Fase 4 — Nieuwe functionaliteiten
- [ ] DailyRecommendationService.
- [ ] Geplande versus uitgevoerde trainingen vergelijken.
- [ ] Automatische detectie van prestatieontwikkelingen.
- [ ] Dynamische trainingszones.
- [ ] Contextbewuste AI-assistent.
6. Wat ik absoluut zou behouden
   Ik zou niet proberen om de app nog ingewikkelder te maken om het ingewikkelder te maken.

Deze bestaande zaken zijn juist sterke punten:
- Walk-forward-validatie.
- Bevroren wedstrijdvoorspellingslog.
- Medianen en MAD voor robuuste baselines.
- Permutation tests.
- Geen universele fitnessscore.
- Geen ongefundeerde blessurevoorspellingen.
- Onderscheid tussen gemeten, berekend en geschat.
- De bestaande design tokens en dark mode.
  Vooral het principe dat een nieuw voorspellingsmodel eerst beter moet presteren dan een naïeve baseline vind ik uitstekend. Geplakte tekst (2)(1).txt


Nog één belangrijke ontwikkelregel: wanneer je een algoritme aanpast dat een classificatie verandert, zou ik eerst op je historische data een vergelijking uitvoeren: welke dagen, trainingen en conclusies veranderen? Pas daarna de nieuwe berekening activeren. Dat staat ook in je eigen richtlijnen. Geplakte tekst (2)(1).txt

7. Mijn uiteindelijke top 5
   Als ik de volledige applicatie mocht doorontwikkelen, zou ik persoonlijk deze vijf projecten kiezen:
   Rang	Project	Waarom?
   1	Data quality & unknown/rest	Voorkomt dat alle andere analyses verkeerde input krijgen.
   2	Centrale statistische classificaties	Zorgt dat je applicatie overal dezelfde conclusies trekt.
   3	Daily training recommendation	Maakt van een analyse-app een echte Running Coach.
   4	Dashboard redesign	Maakt de applicatie dagelijks veel prettiger in gebruik.
   5	Persoonlijk wedstrijdmodel	Een van de waardevolste toepassingen van je historische data.
   Mijn belangrijkste onderscheid:
- De eerste twee maken de app slimmer en betrouwbaarder.
- De volgende twee maken de app veel bruikbaarder.
- De vijfde maakt een bestaande belangrijke functionaliteit aanzienlijk beter.
  Ik zou voorlopig geen tijd steken in nog meer AI-functies, extra statistieken of nieuwe grafieken. Eerst moet de applicatie uitstekend zijn in het interpreteren van de gegevens die ze al heeft.

Mijn ultieme doel voor jouw Running Coach: je opent de applicatie 's morgens en binnen vijf seconden weet je hoe je ervoor staat, wat je vandaag best doet, waarom dat het advies is en hoe zeker de applicatie daarvan is. Daarna kun je doorklikken naar alle statistische onderbouwing.

Dat is voor mij het verschil tussen een dashboard met heel veel hardloopdata en een echte persoonlijke Running Coach.
