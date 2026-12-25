# Context pack — start here (agents)

This folder is the compressed map of the repository. It exists so an agent can start work without reading all
431 Kotlin files, 41 templates and tests. Read the small set of documents that matches the task, then open only the
source files (and lines) you need.

The whole codebase is roughly **4 MB / ~1,000,000 tokens** of Kotlin, tests, templates and JS. Reading it all for
every request is slow and burns the context window. A typical task needs **5–20 k tokens** from this pack plus a few
targeted source slices.

## Reading protocol

1. Read `AGENTS.md` (binding rules) and this file. Both are short.
2. Pick the matching document(s) below. **Do not read every context doc.**
3. Find the exact file/class/route with `docs/context/file-index.md` (generated, one line per file with top-level
   declarations and line numbers) or with `rg`. Example:
   `rg -n "DailyAdvisor|PatternService|/race" docs/context/file-index.md`.
4. Open only the relevant file/line range. Use `rg -n` + `sed -n 'a,bp'` instead of catting whole files. Read tests
   for the area before changing behaviour.
5. Verify claims against current code and tests. These documents are a map, not proof; tests and code are the source
   of truth. Never invent behaviour you did not verify.
6. Do **not** bulk-read `docs/archive/`, `build/`, `.gradle/`, `runner/build/`, `data/`, or bundled vendor JS. Read an
   archive file only when the task names it.
7. After adding, renaming or moving a Kotlin file/class/template/route, run
   `python3 tools/context/build_context.py` to refresh the file index. Keep the curated docs below accurate when you
   change architecture, formulas or routes.

## Which document to read

| Task | Read first | Then inspect |
|---|---|---|
| Any code, calculation, UI, data or persistence task | `AGENTS.md`, this file | the document below that matches the task |
| No code involved (pure deployment/ops, trivial question) | skip this pack | `deploy/*.md` or nothing |
| Page, template, chart, form, navigation, UI/UX | `docs/context/pages-and-frontend.md` + `docs/ui-guidelines.md` | the route's controller + page builder + template |
| Calculation, algorithm, advice, load, recovery, race, plan, physiology, patterns, deviations, pain | `docs/context/calculations.md` (+ `architecture.md` for wiring) | the `core` source-of-truth file + its test, then the runner service |
| Persistence, entity, migration, tenant/multi-user, security, sync, scheduler, caching | `docs/context/data-and-multi-user.md` + `architecture.md` | entity/repository, `DataRevision`, multi-user design before touching security/datasource/schedulers |
| Bug/feature implementation | `docs/context/change-playbooks.md` | the playbook for the kind of change |
| AI prompt / answer | `architecture.md` (AI section) + `docs/ai-integration.md` | `AiAnalysisService`, `PagePromptService`, `ai/` |
| Deployment / server ops | `AGENTS.md` + `deploy/*.md` | — |
| Existing decisions and completed audits | `docs/README.md` → `docs/archive/` only when the task names it | — |

## Documents in this pack

| File | What it holds |
|---|---|
| [`architecture.md`](architecture.md) | Module/package map, bean wiring, request and data flows, caches, schedulers, build/test commands |
| [`calculations.md`](calculations.md) | One-source-of-truth catalogue per domain: formulas, thresholds, version constants, which page uses what |
| [`pages-and-frontend.md`](pages-and-frontend.md) | Route → controller → service → template map, shared fragments, JS helpers, navigation/capabilities, UI rules |
| [`data-and-multi-user.md`](data-and-multi-user.md) | Domain entities/tables, repositories, provenance, cache invalidation, Strava/Garmin adapters, tenant architecture |
| [`change-playbooks.md`](change-playbooks.md) | Step-by-step recipes and pitfalls for common changes, plus verification commands |
| [`file-index.md`](file-index.md) | **Generated** index of every Kotlin file/declaration, HTTP routes, templates, static files and tests |

## Mental model (30 seconds)

- **`core/`** — pure Kotlin, no Spring. Domain models, calculations, verdicts and rules live here and are unit-tested.
  This is where "one formula, one threshold" is enforced (`com.running.*` packages).
- **`runner/`** — Spring Boot app. Controllers (`frontend/`, `tenant/web/`, `garmin/web/`), service assembly
  (`analysis/`), page builders (`*Page.kt`/`*Text.kt`), JPA adapters (`*/db/`), HTTP clients (`*/adapter/`),
  tenant/multi-user (`tenant/`), config. It wires `core` use cases (`config/AppConfig.kt`).
- **Pages are read-only computed on demand** (except explicit `POST` forms / sync actions). Derived results are
  cached per tenant/day/data revision, not persisted (only stored inputs + daily advice snapshots + plans/goals/pain).
- **Honesty rules**: distinguish measured / calculated / estimated / unknown; never invent missing data; Daily Advisor
  is the sole daily training decision authority; AI explains, never decides.

## Maintenance

- `python3 tools/context/build_context.py` regenerates `file-index.md`.
- `python3 tools/context/build_context.py --check` fails when the index is stale (useful in CI/pre-commit).
- Curated docs are intentionally compact. When a change alters public routes, package responsibilities, a formula or
  a central definition, update the matching context doc in the same commit.
