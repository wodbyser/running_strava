# New feature ideas

> **Archived 2026-12-05.** Historical background, not the active list. Current improvements: [`docs/improvement-plan.md`](../improvement-plan.md).

Written 30 Nov 2026 after a look through the whole app (code, pages and backlog).

## Short answer

The **analysis** side is close to done. The app already covers recovery (HRV, resting HR, sleep, Body Battery),
performance (efficiency, drift, threshold, intervals), training load, race prediction and pacing, run comparison,
training ratings, AI prompts and multi-user. More formulas would add little.

What is missing is **the runner's own input** and **things that happen without opening the app**. The app only knows
what the watch measured. It does not know how a run felt, which shoes you wore, whether something hurt, or what you
plan to do next week. That is where the biggest gains are.

Fix the open points in [`verbeterpunten.md`](verbeterpunten.md) first, especially the "what do I do today" card on
the Dashboard. New features are only worth it when the current answers can be trusted.

---

## Ideas, most useful first

### 1. "How did it feel?" after each run
**What:** a small form on the activity page: effort score 1 to 10, a short note, and tick boxes such as "legs heavy",
"slept badly", "hot", "ill".
**Why:** many pages say "we can't know how it felt". With this, the rating, the load and the AI prompt can use it.
Effort × minutes is also a simple, proven load measure (session RPE) that works without a heart-rate strap.
**Effort:** small. One table, one form.

### 2. Pain and injury journal
**What:** log a pain spot, how bad (0 to 10) and whether it is getting better. Show it on the load timeline.
**Why:** you had a shin stress fracture. The app sees load spikes but cannot link them to complaints. Pain should
always count more than a good recovery score. This is backlog items #60 to #68, all still "not started".
**Rule:** describe, never predict. "You ran 40 % more than usual and logged shin pain twice" is fine.
"Injury risk: high" is not.
**Effort:** medium.

### 3. Shoe tracker
**What:** kilometres per shoe, using the shoe Strava already sends with each run (`gear_id`). Warn near a limit you
choose (for example 600 km). Optional: does your heart rate or pace differ per shoe?
**Why:** cheap to build, useful every week, and old shoes are a common complaint from runners.
**Effort:** small. The data is already being fetched.

### 4. Weekly plan and calendar (BUILT: `/plan`)
**What:** plan the coming week (type of run per day, for example "easy 8 km", "intervals"). After the week the app
shows planned against done. The page also estimates the planned load from your own comparable runs and compares it
with the average of the four complete weeks before, so it can warn "this week is about 30 % heavier than your usual
build-up" before you run it.
**Why:** "Volgende training" suggests one session. A week view links race goals, load and recovery to what you
actually intend to do. The app can then say "this week is 30 % heavier than your usual build-up" *before* you run it.
**Effort:** medium to large.

### 5. Weather on every run
**What:** fetch temperature, humidity and wind for the start time and place of each run (free source such as
Open-Meteo, no key needed).
**Why:** heat raises heart rate and makes runs look worse than they are. The efficiency and drift pages already
skip warm runs; real weather data would let them explain the difference instead of dropping the run.
**Effort:** small to medium.

### 6. Automatic sync when you finish a run
**What:** use Strava webhooks, so Strava tells the app when a new run is uploaded.
**Why:** now the sync runs at 06:00 or when you press the button. With a webhook the run and its rating are there
a minute after you stop your watch.
**Effort:** small. The public URL via Tailscale Funnel already exists.

### 7. Weekly summary by e-mail or push
**What:** every Monday a short message: last week's km and load, recovery trend, one thing to watch.
**Why:** the app only helps when you open it. A weekly push is backlog item #80 ("automated weekly coaching review").
It can reuse the AI prompt that already exists.
**Effort:** small to medium.

### 8. Install on your phone (PWA)
**What:** add a manifest and icon so the site can be added to the home screen and opens full-screen.
**Why:** you check runs on your phone right after running. It feels like an app without building one.
**Effort:** small.

### 9. Training blocks side by side (BUILT: `/blocks`)
**What:** pick two periods (for example the 8 weeks before two races) and see load, recovery and fitness change next
to each other.
**Why:** answers "what worked last time?". Parts exist already (`/compare`, race history); this would join them.
Backlog items #74 and #75.
**Effort:** medium.

### 10. "What if" for a race
**What:** move sliders for temperature, hills or a slower start and see the predicted finish time move.
**Why:** makes the race page more playful and helps choose a realistic goal. Backlog item #57.
**Effort:** medium. Must stay a rough estimate, clearly labelled.

---

## Ideas I would **not** build (yet)

| Idea | Why not |
|---|---|
| One overall "fitness score" | The app chose on purpose to show the parts, not one magic number. Keep it that way. |
| Injury risk prediction | No reliable model exists; it would give false comfort or false alarm. |
| Illness detection | Medical claims need strict rules. Logging "ill" in idea 1 is the safe version. |
| Social features (friends, leaderboards) | Strava already does this well. |
| More statistics pages | There are already many. More pages make the app harder to read, not better. |

## Suggested order

1. Fix the high items in `verbeterpunten.md` (trust first).
2. Quick wins: **shoe tracker**, **PWA**, **webhook sync**.
3. Biggest value: **"how did it feel"** and the **pain journal**.
4. Then: **weather**, **weekly summary**, **weekly plan**.
5. Later: **block comparison** and **race "what if"**.
