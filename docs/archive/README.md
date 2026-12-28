# Archive

Frozen documents. Nothing here is current, and nothing here should be read to decide what to build or how the app
works today. Each file starts with a banner saying where the current version lives.

## What replaced what

| Archived file | Was | Current version |
|---|---|---|
| `GARMIN_API.md`, `GARMIN_API_AGENT_REFERENCE.md`, `GARMIN_ROADMAP.md`, `GARMIN_PROGRESS.md`, `GARMIN_AGENT_PROMPT.md` | Garmin spec, roadmap, progress and agent prompt from before the build | [`garmin-status.md`](../garmin-status.md) |
| `garmin-phase-2-design.md` … `garmin-phase-5-design.md` | Approved design per phase (thresholds, owner decisions, review notes) | Code; summary in [`garmin-status.md`](../garmin-status.md) |
| `garmin-capability-matrix.md`, `garmin-field-inventory.md`, `garmin-data-provenance.md`, `garmin-sync-design.md`, `garmin-audit-remediation.md` | Gate 0-3 evidence, field dictionary, matching rules, Phase A remediation | Code; summary in [`garmin-status.md`](../garmin-status.md) |
| `garmin-feature-backlog.md`, `garmin-feature-backlog-progress.md` | The 81-item backlog and its per-item status | [`garmin-status.md`](../garmin-status.md) plus `improvement-plan.md` |
| `phase-1-report.md` | First correctness/trust audit (2026-09-25) | Superseded by `phase-2-report.md`, then [`improvement-plan.md`](../improvement-plan.md) |
| `phase-2-report.md` | Audit with the improvement track (statuses now out of date) | [`improvement-plan.md`](../improvement-plan.md) |
| `verbeterpunten.md`, `improvement-proposals.md`, `new-feature-ideas.md` | Earlier improvement reviews and idea lists | [`improvement-plan.md`](../improvement-plan.md) |
| `MULTI_USER_PROGRESS.md`, `MULTI_USER_PROMPT.md` | Phase-by-phase build log and reusable prompt (feature complete) | [`multi-user-status.md`](../multi-user-status.md) |
| `deploy-agent-prompt.md` | One-time Windows install prompt (install is done) | `deploy/DEPLOY.md`, `deploy/START-STOP.md` |
| `improvement-plan.md` | Completed improvement plan, all statuses and the original review text (now implemented or deliberate limitation) | [`improvement-plan.md`](../improvement-plan.md) |
| `improvement-plan2.md` | Read-only audit of 17 December 2026: findings, code/test/browser/data evidence and priorities (follow-up statuses in the addendum) | [`improvement-plan.md`](../improvement-plan.md) |
| `GAP_improvements.md` | Requirements and acceptance criteria for GAP-EF comparisons and terrain-aware race pacing (built behind the default-off switch) | Code; deliberate limitation in [`improvement-plan.md`](../improvement-plan.md) |
| `weekly_recommendation.md` | Weekly planner specification, phase status, audits and validation (feature done) | Code; deliberate limitations in [`improvement-plan.md`](../improvement-plan.md) |
| `verified-improvement-audit.md` | Read-only audit of 22 December 2026: six verified improvements IMP-01 to IMP-06 with evidence and acceptance criteria (all implemented) | Code; [`verified-improvement-implementation.md`](verified-improvement-implementation.md) |
| `verified-improvement-implementation.md` | Implementation report for IMP-01 to IMP-06: changes, tests, measurements and browser checks (done, archived 2026-12-23) | Code; this file is history |
| `improvement-audit-2026-12-23.md` | Read-only audit of 23 December 2026: four verified improvements AUD-01 to AUD-04 with evidence and acceptance criteria (all implemented) | Code; this file is history |
| `improvement-audit-2026-12-24.md` | Read-only audit of 24 December 2026: seven verified improvements AUD-05 to AUD-11 with evidence and acceptance criteria (all implemented) | Code; this file is history |
| `improvement-audit-2026-12-26.md` | Audit of 26 December 2026: four verified improvements AUD-12 to AUD-15 with evidence and acceptance criteria (all implemented in the same round) | Code; this file is history |
| `improvement-audit-2026-12-27.md` | Audit of 27 December 2026: three verified improvements AUD-16 to AUD-18 with evidence and acceptance criteria (all implemented in the same round) | Code; this file is history |
| `multi-user-design.md` | Multi-user design, phases, owner-safety rules and review corrections (built and complete, flag off) | [`multi-user-status.md`](../multi-user-status.md), [`multi-user-capabilities.md`](../multi-user-capabilities.md) |

## Files that are still useful as reference

These hold information that is not repeated elsewhere. Read them only for the specific question named:

- `garmin-field-inventory.md`: every Garmin field with its observed type, null rate and documented unit.
- `garmin-phase-2-design.md` … `garmin-phase-5-design.md`: why a threshold or formula is what it is, and which owner
  decisions shaped it. Code comments point here.
- `garmin-data-provenance.md`: how a Garmin activity is matched to a Strava activity.
- `MULTI_USER_PROGRESS.md`: the per-phase session log and the owner decisions behind the multi-user build.
- `multi-user-design.md`: why the tenant isolation, source modes and security rules are shaped this way before
  changing `SecurityConfig`, datasource/JPA selection or schedulers.
- `weekly_recommendation.md`: why the weekly planner is structured as it is, plus its design rationale and validation history.
- `verified-improvement-audit.md` and `verified-improvement-implementation.md`: the evidence behind `DataRevision`,
  cache invalidation, revision-keyed aggregate caches and the measured before/after timings.
- `improvement-audit-2026-12-23.md`: the evidence behind the recovery-report cache, the `/ai` panel ids, the `/load`
  band labels and the phone tap-target fixes.
- `improvement-audit-2026-12-24.md`: the evidence behind the gated terrain confirmation, the pain-aware AI guardrail,
  the reps-derived weekly distance, race-goal parser bounds, the per-tenant Strava coordinator, the recency wording
  and the zone provenance fixes.
- `improvement-audit-2026-12-26.md`: the evidence behind the completed-today weekly plan and display fixes, the
  blocks resting-HR/HRV rounding fix and the period-aware window hint.
- `improvement-audit-2026-12-27.md`: the evidence behind the single unrounded race prediction time, the dashboard
  week progress percentage and the Dutch plural formatting.

## Rule for agents

Do not load the archive as context by default. Open a file only when the task names the area (for example: changing
the Garmin activity matcher) and the active document points here.
