# In-app AI answer (LangChain4j + OpenRouter)

The app builds a large prompt per page. Every analysis page has one **Vraag AI** button in its page head; that
button opens a side panel (a full-width sheet from the bottom on a phone) with the page's own prompt, a question
field and the buttons Kopiëren, Downloaden and (only with `AI_API_KEY`) Beantwoorden. The panel sends the existing
prompt to the configured LLM and shows the answer next to it. The prompt text is unchanged.

**Kopiëren is the main route**, not Beantwoorden: the free models on OpenRouter are busy most of the time, so the
panel copies the prompt plus the question (`<vraag>…</vraag>`) as one block for any external chatbot. Downloaden
writes the same text. Beantwoorden is the extra, styled as a secondary action.

The panel loads the prompt only when it opens (`GET /ai/prompt?page=…`), so no page gets slower. The context follows
the page: a training brings that training, the load and recovery around its date, the zones, comparable earlier
trainings and (when entered) the owner's plan for the following 21 days and upcoming race goals; Belasting brings the load; Herstel the Garmin recovery; the sleep-phase button in the Slaap card has its own focused prompt (`page=sleep`); Prestaties the trend analysis; Patronen the six
patterns; Wedstrijd the forecasts, goals and pacing plan; and Pain and Afwijkingen their own journal. `/ai` stays the
prompt for the whole history and lives in the profile menu as **AI-analyse**.

## Chosen provider and model

**OpenRouter** (`https://openrouter.ai/api/v1`) with the free model **`particle-ai/particle-1:free`** by default.

- OpenRouter's free tier has no mandatory cost and no per-request token cap.
- The API is OpenAI-compatible, so LangChain4j's OpenAI client covers it.
- OpenRouter does not log prompts/completions by default, and only routes to providers that train on data if you
  opt in.
- Free models are explicitly "not suitable for production". That is acceptable here: this is a personal app with
  low volume, and the feature is optional.

Everything is configuration; the code has no provider-specific branch. Switching to another OpenAI-compatible
provider means setting `AI_BASE_URL`, `AI_MODEL`, `AI_PROVIDER_NAME` and `AI_API_KEY`.

## Getting a free OpenRouter key

1. Go to <https://openrouter.ai/> and sign in.
2. Open **Keys** and create a key.
3. No card is needed. Copy the key once; it is shown only at creation.

Put it in the environment (see below). Never commit it.

## Environment variables

| Variable | Default | Meaning |
|---|---|---|
| `AI_API_KEY` | *(blank)* | Provider key. **Blank = feature off**: no outbound call, no AI button, the prompt page is unchanged. |
| `AI_ENABLED` | `true` | Set to `false` to switch the feature off even when a key is present. |
| `AI_BASE_URL` | `https://openrouter.ai/api/v1` | OpenAI-compatible endpoint. |
| `AI_MODEL` | `particle-ai/particle-1:free` | Default model ID. It is the first entry of the model list in the page. |
| `AI_PROVIDER_NAME` | `OpenRouter` | Label shown in the page, e.g. `via OpenRouter`. |

Where to put them:

- **On the server**: `deploy/.env` (the deploy compose file reads that file).
- **Local `./gradlew :runner:bootRun`**: the repo-root `.env`; the Gradle convention plugin loads it automatically.

The other limits have sensible defaults in `runner/src/main/resources/application.yml` and normally do not need
changing:

```yaml
app.ai:
  temperature: 0.3
  max-output-tokens: 4000
  timeout: 90s
  max-prompt-chars: 60000
  max-requests-per-hour: 10
```

## Choosing the model in the page

The AI card has a **Model** dropdown above the buttons. It lists the free models the provider offers, so a
model that is temporarily busy can be swapped for another without touching `.env` and restarting.

- The list comes from `GET {AI_BASE_URL}/models`, filtered to ids ending in `:free` **and** with an explicit
  price of `0` for prompt and completion. It is cached for an hour; one failed fetch keeps the previous list
  (or shows only the default), so a slow catalogue never blocks a page.
- `AI_MODEL` is always the first entry and always selectable, even when the catalogue cannot be read.
- The browser sends only a model **id**, never a URL or a key. The server refuses anything that is not the
  configured default or on the free list (`400`, "Dat model staat niet in de lijst met gratis modellen"), so a
  typo or a manipulated request can never bill a paid model.
- A request that fails because the model is busy (429) or gone (404) does **not** count towards
  `max-requests-per-hour`: otherwise a few attempts across models would exhaust the hourly budget. Other
  failures (timeout, empty answer) do count.
- The choice is per request, but remembered in the browser (`localStorage`, key `rc.aiModel`) so a reload or the
  other prompt pages keep the model you picked. A stored id that is no longer in the list is ignored.

## Changing model or provider

The free catalogue changes. Check the current models with:

```bash
curl -s https://openrouter.ai/api/v1/models | jq '.data[].id' | grep ':free'
```

Then change only `AI_MODEL` (and restart). Never hardcode a model list in a file; the app sends whatever
`AI_MODEL` says.

| Provider | `AI_BASE_URL` | Notes |
|---|---|---|
| OpenRouter | `https://openrouter.ai/api/v1` | Default. Free models end in `:free`. |
| Groq | `https://api.groq.com/openai/v1` | 30 req/min, 1,000 req/day, but **8,000 tokens/min** is also a per-request ceiling. The larger prompts are rejected (HTTP 413). Only for short prompts. |
| Google Gemini | `https://generativelanguage.googleapis.com/v1beta/openai/` | Generous free limits, but the Gemini terms effective 23 Mar 2026 say API clients for users in the EEA, Switzerland or the UK may only use **Paid Services**. This app is deployed from Belgium, so use a paid key if you choose Gemini. |
| Mistral | `https://api.mistral.ai/v1` | ~1 req/s and ~500k tokens/min, but free API access is uncertain since Nov 2026 and data may be used for training. Not recommended. |
| Ollama / LM Studio | `http://localhost:11434/v1` | Local and free; set `AI_API_KEY=local` (the client requires a non-blank value). |

Excluded providers (paid trial only, token caps, credits, non-commercial terms): Cerebras, GitHub Models,
Together, HuggingFace, Cohere.

## Free-tier limits (OpenRouter)

- **20 requests per minute** and **50 requests per day** for accounts that have bought less than $10 in credits.
- **1,000 requests per day** after a one-time purchase of at least $10 in credits. That purchase is optional and
  is never required for this feature.
- Failed requests can count towards the quota.
- Token limits and the list of `:free` models change without notice.
- A free model also shares an upstream pool with everyone else. A popular model such as
  `google/gemma-4-31b-it:free` can return 429 for hours while another `:free` model answers fine, even when your own
  daily quota is almost untouched. That is what the model dropdown is for: pick another entry and ask again. To check
  your own quota, call `/api/v1/key` and read `free_model_daily_requests`.
- The shipped default is a pragmatic pick that was verified end-to-end, not a guarantee. Change it whenever the
  catalogue shifts.

## Cost traps

- Nothing is billed for a model ID that ends in `:free`.
- A key spending limit of `$0` in the OpenRouter dashboard does not block `:free` models: they cost nothing, so
  there is nothing to charge. A 429 with such a key is the free-tier/upstream limit, not the `$0` limit.
- A model ID **without** `:free` can bill your account. Keep `AI_MODEL` on a `:free` model unless you deliberately
  want to pay.
- Buying credits is optional. The default configuration never requires it.
- The app itself never charges anything; only the provider account can.

## Privacy

- The app does not store prompts or answers: no database row, no file, no in-memory history. The answer is rendered
  in the page and disappears on reload.
- The app does not log prompts or answers. On a failure it logs only the failure kind and the Java exception class.
- The API key is server-side only. It never appears in HTML, JSON, JavaScript, logs or error messages.
- OpenRouter does not log prompts/completions by default (you can check your account's privacy setting).
- **Recovery prompts contain health data** (HRV, resting heart rate, sleep, Body Battery, stress). Herstel, Klachten
  (the user's own pain journal) and the training page include it; the panel explains that next to the answer button.
  Prompts that contain the pain journal say so in their guardrails and that those entries are user-reported, not a
  medical measurement or diagnosis. Sending it is a deliberate click by the user, never automatic.

## Timeouts, retries and limits

- One call per click, no streaming, no background job.
- `maxRetries = 0`: a 429 or 5xx fails fast instead of hanging. The user can click again.
- `app.ai.timeout` (90 s default) bounds the request.
- Per browser session: at most `max-requests-per-hour` (10) calls in a rolling hour, and only one call in flight.
- A prompt longer than `max-prompt-chars` (60,000) is refused before any network call; the page tells the user to
  copy it to an external chatbot instead.

## The panel's one prompt route

`GET /ai/prompt?page=<key>&…`, JSON. The page key comes from the button (`data-ai-page`); the query string of the page
itself is sent along, so periods, weeks and filters are respected. A training adds `activityId`; the next-training
form is read from the form itself even before it is submitted.

| Key | Page |
|---|---|
| `today` | Vandaag |
| `week` | Week |
| `plan` | Plan bewerken |
| `nextTraining` | Volgende training |
| `activity` | Overzicht, Analyse en Beoordeling van één training |
| `load`, `loadResponse` | Belasting, Reactie op training |
| `recovery` | Herstel |
| `performance` | Prestaties |
| `patterns` | Patronen |
| `race` | Wedstrijd, Voorbereiding en Terugblik |
| `pain` | Pijn en klachten |
| `deviations` | Afwijkende trainingen |
| `compareRuns`, `comparePeriods`, `blocks` | De drie weergaven van Vergelijken |

The response is `{"title", "prompt", "downloadName", "aiEnabled"}`; an unknown page or a training without an id is a
400 with a Dutch `error`. The panel downloads the text itself, so there is no download route per page.

Every prompt ends with one fixed instruction: split the answer into **Gemeten feiten**, **Statistische verbanden**,
**Mogelijke verklaringen** and **Speculatie**. The panel shows those four headings when the model uses them.

Every prompt tells the model not to blindly trust measured heart rate: the wrist optical sensor can be wrong (cold
weather, a loose or wet watch), so the model must check HR against pace, duration, structure and fatigue. In interval
sessions with equal reps and pace, HR should rise rather than fall over the set; a sudden drop (e.g. above 180 bpm in
the first reps, then 160–170 bpm without the pace slowing) is treated as a likely measurement error, and the training
is judged on pace and structure with the HR flagged as unreliable. The rating prompt repeats this check per rep.

The next-training prompt includes the app's resolved HR and pace zones (the same block and provenance as the
physiology page) and tells the model to base its recommended HR ranges on them; whether max HR is a Garmin/manual
setting or an app estimate is read from the max-HR line instead of being assumed. The general `/ai` prompt includes
the same resolved HR/pace zones block, and adding the recovery toggle removes the "Rusthartslag: niet beschikbaar"
line. The period-comparison prompt prints
the explicit dates of both periods. The legacy `/rate-training/prompt` routes use the same full training-page context
as the Vraag AI panel (load, recovery, zones and comparable runs), not only the base rating prompt.

The next-training prompt and the prompt for rating a completed training add a `<coachingsprincipes>` block that steers
the model to performance development rather than default risk avoidance: judge a demanding session as
executable/optimal/needing adjustment on the data, do not lower pace or distance without concrete signals, and give a
clear ambitious advice or verdict with conditions to adjust. It explicitly keeps the honesty rules and does not appear
in the deterministic Daily Advice or Week prompts, where the app decides and the model may not raise intensity.

The goal race of the next-training form and prompt defaults to the first upcoming saved race goal (distance, date,
target time and name); a choice made in the form wins.

The next-training prompt also includes `<geplande_trainingen>` when the user's own plan has rows between the training
date and the following 21 days: kind, distance, structure, pace, note and rest days, with dates. When only part of the
period has plan rows it says how many days have a row and that days without a row are unknown (not filled in), not a
rest day and not a training. When no plan rows exist the block is omitted completely, so a forgotten plan is never read
as rest or as a plan.

The prompt for rating a completed training includes the same `<geplande_trainingen>` block, anchored on the activity's
own date (the training day plus the following 21 days), so the model can judge whether the session fits the days
after it (recovery before a quality session, long-run spacing, week volume). It also adds `<doelwedstrijden>` with
the saved race goals on or after that date (distance, name, date, days away, target time). Both blocks are omitted
when empty, and the rating prompt only refers to plan days or goals when the matching block is present; days without
a plan row are unknown, not rest.

The old prompt routes (`/today/prompt`, `/week/prompt`, `/next-training/prompt`, `/rate-training/prompt`,
`/compare/prompt`, `/compare-runs/prompt`) and their `/download` variants still work for old links and bookmarks, but
no page links to them any more.

## Endpoint

`POST /ai/answer`, `application/x-www-form-urlencoded`, fields `prompt` and optional `model`. The response is JSON:

| Status | Body | When |
|---|---|---|
| 200 | `{"answer": "...", "model": "...", "provider": "OpenRouter"}` | Success |
| 400 | `{"error": "De prompt is leeg."}` | Blank prompt |
| 400 | `{"error": "Deze prompt is te groot om te versturen. …"}` | Longer than `max-prompt-chars` |
| 400 | `{"error": "Dat model staat niet in de lijst met gratis modellen. …"}` | `model` is neither the default nor on the free list |
| 429 | `{"error": "..."}` | Local hour limit, an in-flight call, or the provider's rate limit |
| 502 | `{"error": "..."}` | Rejected key, unknown model, empty answer, other provider error |
| 503 | `{"error": "AI is niet ingesteld op deze installatie."}` | No key / feature off |
| 504 | `{"error": "..."}` | Timeout |

The base URL and the key are never accepted from the client, and a `model` is only honoured when it is the
configured default or on the server-side free list. There is no GET variant.

## Troubleshooting

- **401 / 403**: the key is wrong, revoked or lacks access. Create a new key and restart.
- **429**: the model is busy (upstream shared pool) or your free quota is used up. Pick another model in the
  dropdown and ask again; that attempt does not count towards the hourly limit. Or copy the prompt to an
  external chatbot.
- **404**: the model ID disappeared from the catalogue. Pick another `:free` model in the dropdown, or update
  `AI_MODEL` for the default.
- **400 / 413**: the prompt is larger than the provider accepts (Groq's 8,000 TPM is the usual cause). Use
  OpenRouter's `:free` models, which have much larger context windows.
- **504**: raise `app.ai.timeout`, or retry later.
- **"Het model gaf een leeg antwoord"**: some free models are reasoning models that spend the whole
  `max-output-tokens` budget on reasoning and return no text. Pick another model in the dropdown (the
  `nemotron-…-reasoning` entries are the usual suspects), or raise `app.ai.max-output-tokens`.
- **Button missing**: `AI_API_KEY` is blank or `AI_ENABLED=false`. The page then shows
  "AI is niet ingesteld." and everything else keeps working.

## Verify manually

1. Open a page with a **Vraag AI** button (Belasting, Herstel, Prestaties, Patronen, Wedstrijd, Plan, Week, Vandaag,
   the three Vergelijken views or a training). The panel opens, shows the skeleton, then "prompt klaar" and the
   prompt in monospace. Closing and reopening the same page keeps the question; the page itself loads exactly as
   before (the prompt is fetched only on open).
2. Check the prompt follows the page: change the period on Prestaties or open a different training and the text
   changes. Check Escape and a click next to the panel both close it.
3. Without a key: copy and download work, and the panel explains that answering is not configured. `/ai` in the
   profile menu still works as before.
4. Type a question and click **Kopiëren**: the clipboard holds the prompt plus `<vraag>…</vraag>`. Downloaden saves
   the same text.
5. With a key: click **Beantwoorden**. You should see the spinner with an elapsed counter, then the Dutch answer;
   when the model uses the four headings they appear as headings. Open the network tab to check `POST /ai/answer`
   gets the prompt plus `<vraag>…</vraag>`. A 429 or an empty answer is normal for a busy free model; then Kopiëren
   is the way out, and the panel says so.
6. The **Model** dropdown lists the provider's free models with the default first. Pick another one, ask again and
   check in the network tab that `model=` in the POST body is that id. A paid id pasted by hand must give a 400.
7. Click again while a call is running: nothing extra is sent. Temporarily use a wrong key: the panel shows a clear
   Dutch error and the page source contains no key.
8. The old routes above still answer and still download, although no page links to them.
