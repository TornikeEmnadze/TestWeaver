# TestWeaver

TestWeaver is a university capstone investigating whether reviewed business requirements and architecture improve the defect-detection effectiveness of AI-generated backend tests. Neo4j retrieves dependencies and requirements; the platform generates REST Assured Maven projects and executes API and PostgreSQL assertions.

TestWeaver can export REST Assured tests for a supported uploaded HTTP API. The operator supplies its test deployment URL, credentials and any named PostgreSQL checks. The built-in worker runs the library demo. An order fulfillment example exercises the independent Maven export on a second domain.

Read the [detailed progress report](SummeryOfProgress.md), [inspectable evidence example](evidence/library-inventory/README.md) and [planned evaluation](evaluation/README.md).

| Development result | Outcome | Interpretation |
| --- | --- | --- |
| Maintained fixture on reference service | 17 steps passed | Execution pipeline verified. |
| Same fixture on seeded inventory defect | Expected stock 0, actual 1; seven passed, one failed, nine skipped | Maintained suite detected the defect. |
| Separate unedited Gemini draft on reference service | Six generated steps compiled and passed | AI feasibility only; inventory/idempotency checks were missing. |

The fixture runs were recorded on November 7, 2026; the AI run on November 8. **AI-generated detection of the seeded defect has not been demonstrated.** The evidence export was verified on November 9. Historical runs have no tested Git commit because the repository was uncommitted; original artifact hashes and dates are retained in the public provenance record.

## Run locally

Install Docker Desktop with the Linux engine running and Node 20.19+ or 22.12+. The first build needs internet access. From the repository root:

```powershell
# First setup only. Keep an existing .env.
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
npm ci
docker compose build test-image
docker compose up --build -d --wait --wait-timeout 300
npm run worker
```

Keep the worker terminal open. It starts a disposable Docker container for each test run. Open [TestWeaver](http://127.0.0.1:5173), open **Test scenarios**, choose **Import, borrow and return**, then:

1. Prepare the scenario and inspect its steps and source references.
2. Approve that version.
3. Generate a Maven project or run the tests against the reference library.
4. Open a job to inspect step evidence and download its artifacts.
5. Rate its usefulness and optionally make the notes available to later jobs.

The **Seeded inventory defect** target deliberately skips the stock decrement. Its run should fail at `borrowed-stock`, with expected `0` and actual `1`. The **Catalog timeout** workflow should pass when the library returns HTTP 504 and no book is saved.

For the document-first demo, open **Project sources** and select `openapi.json`, `business-rules.md` and `architecture-design.md` from `fixtures/library-context/`. Import them under a project such as `library-docs`. Select a document to inspect its saved text. Load the library fixture candidates, inspect their evidence, and approve the graph snapshot. Then plan with the fixture provider. Editing a scenario creates a new draft; new source imports invalidate the active context approval. Prior versions and execution reports remain available.

For your own supported documents, choose an extraction provider and **Extract candidates** or start a manual graph review. Inspect source lines, rules, dependencies and named DB mappings. Conflicting normalized claims, ambiguous producers, cycles and missing endpoints block graph approval. A failed extraction preserves its original response and, when possible, opens the candidate JSON for correction.

### Try a different API

1. In **Project sources**, import an OpenAPI 3.0/3.1 or Swagger 2.0 contract (JSON or YAML). Include business requirements and architecture as Markdown or plain text. For an example, use the contract, requirements, architecture and optional `checks.db.json` in [the order fixture](fixtures/orders-api/). Its `scenario.json` is an authored regression input and should stay out of the import.
2. Extract or enter candidate facts, check their sources and approve the graph. Choose **Uploaded API**, enter the test objective, select a configured provider and plan. Optional operation IDs narrow retrieval for large contracts.
3. Review and approve the draft, generate the Maven project and download `tests.zip`. Extract it, set `TEST_BASE_URL` to your test deployment and run `mvn test` with Java 21. The included README documents authentication and the read-only PostgreSQL connection. Step outcomes are saved in `target/results.json`.

The November 18 order regression passed all seven steps on a reference service. With dispatch persistence disabled, the HTTP step passed and the subsequent PostgreSQL assertion failed. The scenario for this comparison was authored.

## Architecture and graph retrieval

```mermaid
flowchart LR
    UI[React review interface] --> API[Spring Boot platform]
    API --> PG[(Platform PostgreSQL)]
    API --> G[(Neo4j approved context)]
    G --> P[Scenario prompt and provider]
    P --> V[Validation and explicit approval]
    V --> J[Java Maven project]
    J --> W[Docker test worker]
    W --> L[Library REST API]
    W --> D[(Library PostgreSQL)]
    L --> D
    L --> S[Catalog HTTP stub]
    W --> API
```

Neo4j retrieves approved, project-scoped prerequisites, value producers, business rules, database checks and external-service calls through [fixed Cypher queries](graph). There is no model-written Cypher or relational retrieval fallback. Source references and retrieved context are retained for review.

Platform PostgreSQL stores documents, snapshots, scenarios, approvals, artifacts and ratings. A separate library database stores books, members and loans; generated JDBC assertions use a restricted account and run-scoped queries. Ratings marked reusable inform later prompts without training the model. See [the report](SummeryOfProgress.md#how-the-graph-database-is-used) for details.

## Feature architecture documents

Upload up to five files, 1 MB each and 2 MB total. Contracts support local references and inline paths. The runtime supports JSON HTTP bodies. Convert PDF or image-based designs to Markdown or plain text and bundle external contract references before import. Start with the [feature template](fixtures/feature-design-template.md) or [library design](fixtures/library-context/architecture-design.md).

Review dependencies, transactions, database effects, retries and failure behavior before approving graph facts. Architecture-derived coverage improvement remains a research question.

## Optional Gemini planning

Add `AI_GEMINI_API_KEY` to the ignored `.env`; the default model is `gemini-3.1-flash-lite`. Use [Google AI Studio](https://aistudio.google.com/apikey) with paid billing disabled for free-tier use; [quotas and data terms](https://ai.google.dev/gemini-api/docs/pricing) still apply. OpenAI planning uses `AI_OPENAI_API_KEY` and `AI_OPENAI_MODEL`.

Run `docker compose up -d --wait platform web` after configuration changes. Live calls send source excerpts and reusable feedback to the selected provider. Review every draft. Failed output can be corrected into a separate draft while preserving the original failure.

## Selective job review

Open **Job history** and select **Flagged for review** to find drafts with open questions. TestWeaver checks new extraction and planning jobs locally and assesses older ones from saved artifacts. Job details show the outcome, automated assessment and your own rating separately.

| Score | Evidence |
| --- | --- |
| 1 | A saved model draft failed validation. |
| 2 | Conflicts or required questions block approval. |
| 3 | The draft passed validation, but a coverage or interpretation question remains. |
| 4 | Structural checks passed without a flag. Coverage is still unverified. |
| 5 | The library inventory assertion detected the seeded defect and the same archive passed on the reference. |
| Unrated | Evidence is insufficient, the job failed operationally, or the job type has no applicable check. |

The checks look for extraction warnings, possible confusion between an error code and a status, and missing operations or database checks suggested by the objective and saved Neo4j context. They use wording and mapping names and can miss omissions or flag a valid plan.

For a flagged job, **Preview AI review** shows the evidence before you send it to the configured Gemini model or a free OpenRouter model. For free Gemini calls, use a Google project with billing disabled. TestWeaver cannot check its billing tier and never switches providers automatically. This adapts the structured critique idea from [Real-Matrix](https://github.com/R0manOza/Real-Matrix/blob/main/code/reviewer.py). One attempt is allowed per job, including provider failures. Each accepted suggestion must quote a saved source or graph passage at an exact JSON pointer. A matching quote establishes where the text came from. Its interpretation still needs review. Suggestions never change the graph, scenario, score or reusable feedback.

Two optional switches in the local environment control planning. Both default to false. Recreate the platform service after changing them.

- `TESTWEAVER_REUSE_LESSONS=true` adds up to three distinct missing-parameter reminders backed by the contract validator, saved graph and rejected steps. They must match the project, workflow, snapshot and selected operation. The planning job records them in `verified-lessons.json`.
- `TESTWEAVER_BENCHMARK=true` disables prior user feedback, automated reminders and model reviews. Local scoring still runs. Use fresh isolated snapshots for each benchmark condition.

## OpenRouter models and budgets

Set `AI_OPENROUTER_API_KEY` in `.env`, restart the platform, choose OpenRouter and load the model list. Extraction and planning support explicit per-job model selection. The catalog filters for text/JSON support, context capacity and price; it does not rank test-generation quality.

Input/output price ceilings default to zero. To permit inexpensive paid models, set `AI_OPENROUTER_MAX_INPUT_PER_MILLION=0.25` and `AI_OPENROUTER_MAX_OUTPUT_PER_MILLION=1`, or choose other limits. These are USD per million tokens, **not an account spending cap**; configure a key/account budget separately. Requests disable automatic retry and fallback. Live OpenRouter inference remains untested. See the [routing documentation](https://openrouter.ai/docs/guides/routing/provider-selection) and [implementation report](SummeryOfProgress.md#model-selection-and-feature-design-extensions).

## Checks

Run from the repository root:

| Command | Purpose |
| --- | --- |
| `npm test` | Scenario contract and metrics tests |
| `npm run validate:examples` | Expected valid/invalid contract examples |
| `npm run check:evidence` | Public evidence hashes and result linkage; no Docker/provider needed |
| `npm run check:share` | Git candidate paths, known credential patterns and local links |
| `npm run build` | TypeScript and frontend production build |
| `.\mvnw.cmd -B -ntp verify` | Java checks with Java 21 selected through JAVA_HOME |
| `node scripts/smoke-m1.mjs` | Reference, defect, timeout and isolation checks; needs stack and worker |
| `node scripts/smoke-m2-planning.mjs` | Imported graph review, planning, editing and 17-step execution |

On macOS/Linux use `sh ./mvnw -B -ntp verify`. The wrapper supplies Maven 3.9.11. Additional scripts verify [graph imports/outage recovery](scripts/smoke-m2.mjs), [conflicts/history](scripts/smoke-m2-conflicts.mjs) and [architecture retrieval](scripts/smoke-architecture.mjs). Run outage tests after active jobs finish.

`npm run metrics` reads saved development evidence without model calls. Raw output, corrected drafts and execution outcomes remain separate; missing cost data stays unknown. Reports are local and ignored.

## Execution checks and recovery

With the stack running, use `npm run worker:check` to check the test image, Docker network and service health. The environment remains the maintained library profile: named PostgreSQL mappings, the read-only assertion account and local credential references. This does not configure arbitrary applications.

Stop other workers before `npm run demo`. It starts one worker per run and verifies the reference workflow, inventory defect, timeout, duplicate imports/catalog errors, cleanup and repeated-run isolation. `npm run test:integration` also checks cancellation, interrupted-run recovery, compilation errors and polling through explicitly injected development cases. The integration deadline case deliberately takes three minutes. Neither command calls an AI provider.

Queued executions cancel immediately. Running executions stop after the worker observes the request, then remove their container, work volume and run-scoped data. If a worker dies, restart it: after the five-minute lease expires, cleanup is claimed before another queued test starts. Recovery records TIMED_OUT (or CANCELLED if requested), and rejects the old lease. Cleanup failures remain ERROR and need inspection.

To retry cleanup for one completed execution, run `npm run reset:run -- JOB_UUID`. It refuses active jobs and preserves job artifacts and feedback. Compose startup imports the versioned graph fixtures; no global database wipe is needed for the demo.

Completed executions offer **Download shareable execution summary**. It includes statuses, step/source IDs, timings and input hashes, but omits bodies, assertion values, logs and free-text errors. Original artifacts remain available locally and may contain uploaded data; inspect those before sharing. The worker redacts its configured credentials from uploaded execution reports and logs.

## Optional live catalog check

Default runs use the local HTTP stub. For one low-volume Open Library check, wait for other jobs to finish, then run:

```powershell
docker compose --profile live up --build -d --wait demo-library-live
node scripts/live-catalog-smoke.mjs
docker compose --profile live stop demo-library-live
```

This uses the same adapter with a different base URL. Public catalog availability is separate from the deterministic demo results. A separate live import and cleanup passed on November 14, 2026. Its returned title differed from the fixed stub metadata; live connectivity is not a substitute for deterministic assertion results.

## Repository

| Path | Purpose |
| --- | --- |
| `apps/web` | Scenario review, job history, results and ratings |
| `services/platform` | Context retrieval, approvals, jobs and artifact storage |
| `services/demo-library` | Library API and catalog adapter |
| `contracts` | Scenario schema, validator and examples |
| `graph` | Neo4j constraints and scoped queries |
| `fixtures/library-context` | Library API contract, requirements, graph and scenarios |
| `fixtures/vendor-stub` | Deterministic catalog HTTP service |
| `runner` | Docker worker and generated Java templates |
| `scripts` | Integration and live-catalog checks |
| `evaluation` | Planned research comparison |

The public progress report is `SummeryOfProgress.md`, with selected evidence under `evidence/`. Private project notes, milestone checklists and thesis material stay under ignored `docs/`. Job inputs, original model responses, revisions and execution reports remain in the platform database. Back up these local records separately before moving machines or deleting Docker volumes.

The generated Java layout follows the API-client, model and step organization in [rest-assured-homework](https://github.com/TornikeEmnadze/rest-assured-homework), especially the Booker API examples, and the test-to-steps separation in [PlaywrightHomework](https://github.com/TornikeEmnadze/PlaywrightHomework). The generated code targets the library contract; Playwright is not a runtime dependency.

Before sharing the repository, run `npm run check:share` and inspect `git status --short`. The check examines Git candidate files for excluded build/private paths, known private local credentials and broken Markdown links. It does not commit or push anything. `.env`, generated artifacts, local report files and thesis notes stay ignored; `.env.example` contains synthetic local defaults. The root-level progress report and sanitized evidence are included in the Git candidate set.

## Course material used

Reviewed all 17 READMEs in the local copy of [KIU's AI-Powered Software Development course](https://github.com/ZA-KIU-Classroom/AI-POWERED-SOFTWARE-DEV-SP26). The ideas below were adapted to TestWeaver; the example applications were not copied.

| Source | What TestWeaver uses |
| --- | --- |
| [Lab 3: design review](https://github.com/ZA-KIU-Classroom/AI-POWERED-SOFTWARE-DEV-SP26/blob/a8ee15926e546232c4fa3b9014067c128fada33c/Lab-3/README.md) | Measurable acceptance criteria, a documented data flow and explicit failure behavior; recorded in local design notes. |
| [Lab 5: prototype and cost logs](https://github.com/ZA-KIU-Classroom/AI-POWERED-SOFTWARE-DEV-SP26/blob/a8ee15926e546232c4fa3b9014067c128fada33c/Lab-5/README.md) | Existing real provider calls and usage artifacts; the metrics report aggregates measured tokens and latency. |
| [Lab 7: state and resilience](https://github.com/ZA-KIU-Classroom/AI-POWERED-SOFTWARE-DEV-SP26/blob/a8ee15926e546232c4fa3b9014067c128fada33c/Lab-7/README.md) | Explicit pipeline/approval state; failure records distinguish retrieval, provider and validation stages and retain invocation/retry policy. |
| [Lab 8: audit evidence](https://github.com/ZA-KIU-Classroom/AI-POWERED-SOFTWARE-DEV-SP26/blob/a8ee15926e546232c4fa3b9014067c128fada33c/Lab-8/README.md) | Hash-checked evidence and a metrics export that excludes prompts, source text and correction notes. |
| [Lab 9: metrics and model review](https://github.com/ZA-KIU-Classroom/AI-POWERED-SOFTWARE-DEV-SP26/blob/a8ee15926e546232c4fa3b9014067c128fada33c/Lab-9/README.md) | `scripts/report-metrics.mjs`, missing-data/sample-size handling and separate reporting for original and corrected model outputs. |

The full source inventory, file hashes, adoption decisions and deferred ideas are kept locally in `docs/COURSE_MATERIALS.md` and `docs/COURSE_READMES.json`.

## Troubleshooting

Ports bind to localhost: web 5173, platform 8080, library 8081/8082, stub 8090, PostgreSQL 5433/5434 and Neo4j 7474/7687. Use `docker compose ps` and `docker compose logs --tail=100 platform demo-library neo4j` to check startup. A queued run needs `npm run worker` and the `testweaver-tests:0.3` image. Rebuild the image and restart the worker after updating runner code. If Neo4j is unavailable, scenario preparation fails; restore it and restart the platform to retry projection import. Inspect `results.json` and `runner.log` for failed tests or infrastructure errors.

Stop the worker with Ctrl+C, then use `docker compose down`. Volumes retain saved data; adding `-v` deletes it.

The worker is a trusted local process with Docker access. Recovery requires a running worker and reachable Docker/library services. Artifact retention and arbitrary environments remain unfinished. This is a local university prototype, not a shared deployment.
