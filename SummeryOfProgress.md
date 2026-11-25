# TestWeaver: implementation and research progress

Capstone progress through Milestone 2

## Research question and scope

**Does adding reviewed business requirements and architectural context to an API specification improve the defect-detection effectiveness of AI-generated backend end-to-end tests?**

TestWeaver is the prototype built to investigate this question. It turns reviewed documentation into scenario JSON, generates a Java Maven test project, executes real REST Assured and PostgreSQL checks, and retains the results. Neo4j is mandatory for dependency and requirement retrieval.

TestWeaver can export REST Assured tests for a supported uploaded HTTP API. The operator supplies its test deployment URL, credentials and any named PostgreSQL checks. The built-in worker runs the library demo. An order fulfillment example exercises the independent Maven export on a second domain.

Three kinds of progress must be read separately:

| Category | Current position |
| --- | --- |
| Implemented prototype | Milestones 0–2 support document versioning, graph review/retrieval, planning, scenario validation/editing, approval, Java export, execution, artifacts and ratings within the library scope. |
| Development observations | The maintained 17-step suite detects an intentional inventory defect. A separate unedited AI draft compiles and passes six steps on the reference service. |
| Research evaluation | A controlled comparison of input conditions, with independent benchmark defects and repeated trials, is still planned. No measured advantage from graph or architecture context is claimed. |

Milestone 0 established the local services, scenario contract, persistence and scoped Neo4j queries. Milestone 1 added the real library API, catalog stub, generated Maven projects, test worker and API/database results. Milestone 2 added document import, source-backed graph approval, live planning/extraction, conflict checks and versioned scenario review. The prototype is ready for code review and a local demonstration; it is not a multi-user hosted service.

## Main observations

| Evidence | Observed outcome | What it supports |
| --- | --- | --- |
| Maintained fixture, reference service | 17 steps passed; cleanup passed on November 7. | The maintained end-to-end test and execution pipeline work. |
| Same fixture, seeded stock defect | Seven passed, one failed at stock expected 0 / actual 1, nine dependent steps skipped; cleanup passed on November 7. | The maintained suite detects this particular defect. |
| Unedited Gemini draft, reference service | Six generated steps compiled and passed on November 8. | Feasibility of model-to-scenario-to-Java execution; not defect-detection effectiveness. |
| Earlier Gemini drafts | Two raw drafts failed validation; an explicitly corrected nine-step draft later passed. | Corrections must be reported separately from raw model performance. |

The AI draft checked ACTIVE and RETURNED loan states but omitted inventory and idempotency assertions. **The report does not show that AI-generated tests detected the seeded inventory defect.** Passing tests are also not evidence of complete requirements coverage.

A fresh clone can inspect the [public evidence example](evidence/library-inventory/README.md): source requirement, maintained scenario, Java assertion excerpts, reference/defect execution excerpts, and a separate original AI output with its six-step result. These are saved development runs, not a new evaluation.

**Verification dates:** historical Java/frontend checks and integration observations were recorded on November 7–8, 2026; public evidence was exported and checked on November 9. **Tested commit: unavailable.** The repository had no commits when those runs were made. [Artifact hashes and dates](evidence/library-inventory/provenance.json) identify the retained examples, but cannot retrospectively identify an entire tested source tree. Future evaluation runs must record a committed revision.

## Tools and their responsibilities

The platform separates document interpretation, graph retrieval, code generation and execution. A model proposes structured data; maintained application code controls storage, validation, Java generation and test outcomes.

| Tool | Use in TestWeaver |
| --- | --- |
| Java 21 and Spring Boot | Platform REST endpoints, document handling, graph review, scenario approval, jobs and artifact access. A separate Java service implements the library under test. |
| Maven wrapper | Pins Maven 3.9.11 and builds the Java services. Each exported test project has its own pom.xml and standard source directories. |
| React and TypeScript | Document upload, graph/source inspection, JSON review editors, provider selection, approval, job results and ratings. |
| Vite and nginx | Build the frontend and serve it locally. nginx forwards API requests to the platform. |
| Platform PostgreSQL | Stores source versions, canonical snapshots, retrieval evidence, scenario versions, approvals, jobs, artifacts and feedback. |
| Neo4j Community and Java driver | Stores graph facts and relationships and runs fixed, parameterized dependency and requirement queries. |
| Library PostgreSQL and JDBC | Stores members, books and loans. Generated assertions use named, parameterized queries through a restricted read-only account. |
| Flyway | Applies versioned database migrations so schema changes are repeatable. |
| Gemini adapter | Makes explicit live calls for candidate extraction and scenario planning. The configured model is gemini-3.1-flash-lite. |
| OpenRouter adapter | Offers per-job model selection for extraction and planning within configurable price ceilings. Public catalog and local HTTP tests passed; live inference awaits a key. |
| Fixture and OpenAI adapters | Fixture planning supplies a labeled deterministic baseline. OpenAI is an optional separately configured planner; only its local adapter tests have run. |
| REST Assured and TestNG | Send real HTTP requests and execute the generated Java test methods in dependency order. |
| Lombok and Hamcrest | Reduce request/response model boilerplate and express assertions inside step/helper classes. |
| Allure and execution JSON | Generated projects emit Allure results and a structured execution report. The app currently exposes its JSON report, runner log and test archive. |
| Docker Compose and Node worker | Run the services and execute each queued test archive in a disposable container with a bounded runtime. |
| JUnit, Mockito, Ajv and JSON Schema | Check Java behavior, provider failures, scenario shape, bindings and reporting logic. Integration scripts exercise the real running stack. |

Dependency versions are recorded in the Maven files, package lockfile and Compose configuration. The default catalog is a local HTTP stub, so reference runs do not depend on public internet availability.

## How the graph database is used

The graph stores six kinds of facts: Operation, BusinessRule, Value, DbCheck, ExternalService and SourceDocumentVersion. Each fact and relationship belongs to a project and immutable snapshot. Reviewed facts include approval status, source document ID, source hash, location and the source excerpt used as evidence.

REQUIRES connects an operation to its prerequisite. For the library, returnLoan requires borrowBook; borrowBook requires createMember and importBook. PRODUCES and CONSUMES explain how identifiers flow between operations. For example, importBook produces bookId and borrowBook consumes it. APPLIES_TO connects a business rule to an operation. VERIFIED_BY links that rule to an approved database check. CALLS records an external service dependency. DERIVED_FROM preserves the document origin of a fact.

Five maintained Cypher queries retrieve prerequisites, value producers, applicable rules, database checks and external-service calls. The prerequisite query follows REQUIRES paths up to eight relationships; reviewed graphs are constrained to shorter chains. Every query filters every participating node and relationship by projectId, snapshotId and APPROVED status. Results have explicit bounds, and excessive results fail rather than silently returning an incomplete planning context.

A typical retrieval starts with returnLoan. Neo4j returns the earlier operations needed to obtain loanId, the rules about returning a loan and the associated database checks. The platform saves the complete retrieval bundle in PostgreSQL and attaches it to the planning job. It then deduplicates the facts for the model prompt while retaining the original evidence bundle for inspection.

The model does not write Cypher. It cannot choose another project or query the database directly. The platform invokes the fixed queries with parameters, checks that the snapshot is current and rejects plans that use operations or DB checks outside the retrieved context. It also rejects an operation placed before a retrieved prerequisite.

PostgreSQL and Neo4j serve different purposes. PostgreSQL is the durable source for canonical snapshot content and application state. Neo4j is the required retrieval engine. Canonical facts are projected transactionally with idempotent MERGE operations, then counted and marked READY. If projection fails, the saved snapshot remains available for retry. There is no silent relational fallback when Neo4j is unavailable; the integration test confirmed HTTP 503 and recovery without duplicate facts.

## Document extraction and review

Imports accept OpenAPI 3.0/3.1 and Swagger 2.0 in JSON or YAML, Markdown or plain text, and optional named database mappings, with at most five files, one megabyte per file and two megabytes in total. Text is normalized and hashed. PostgreSQL preserves immutable document versions; database triggers reject attempts to alter saved source content. The parser validates the supported OpenAPI structure, unique operation IDs and local references. It rejects remote references and does not fetch arbitrary URLs.

Parsed operations first enter Neo4j as UNREVIEWED facts. They cannot supply approved planning context. A reviewer can add facts manually, load the explicitly labeled library fixture candidates, or request Gemini or OpenRouter extraction. The general extraction path reads the uploaded documents themselves; it does not require a known fixture hash. Its prompt contains numbered source lines, parsed operation IDs, maintained DB mappings and reusable feedback, with a 200 KB budget.

Extraction returns candidate nodes, relationships and conflicts. Facts cite an existing document and up to 21 source lines. The server verifies ranges, endpoint kinds, mapping IDs, duplicate IDs and graph structure. It retains the original model response, prompt/settings, usage, latency and validation error. Structurally invalid candidates remain editable when the output can be represented as a review; they are never activated automatically.

Business rules may carry normalized claims with subject, predicate, condition and value. The model is asked to identify opposing statements and normalize equivalent concepts. Deterministic checks reject different values for the same subject, predicate and condition. Separate checks reject ambiguous value producers and dependency cycles. Clearing the displayed conflict list does not bypass contradictory claims that remain in the candidate facts.

This is bounded conflict detection. Its semantic accuracy depends on extraction and review; different wording can escape normalization, and a valid source location does not prove that the model interpreted the text correctly. Reviewers must inspect the evidence and decide how competing policies should be resolved. Decisions are preserved in the submitted review, while the original source and model output remain available.

Approval creates a new immutable reviewed snapshot and activates it only after successful Neo4j projection. A new document import invalidates the active context. Stale review submissions and attempts to plan or execute against outdated approvals are rejected. Historical documents, scenarios and reports remain readable.

## Scenario planning and generated Java

Planning uses the reviewed Neo4j context, an exact source-reference catalog, the scenario JSON Schema, supported adapter capabilities and explicitly reusable feedback. The model returns scenario JSON rather than Java, SQL or executable tool commands. The current live adapters use one bounded request with a 90-second deadline and no automatic retry or fallback. Scenario output is capped at 6000 tokens; candidate extraction allows 12000 tokens. Actual provider usage is retained when reported.

The scenario contract describes HTTP steps, named database checks, bounded polling, typed variables, dependencies, source references, assumptions, unresolved questions, cleanup references and approval state. Validation checks the schema, variable availability and types, unique steps, source IDs and locations, graph membership and prerequisite order. Required unresolved questions block approval. Unknown Java or DB mappings cannot proceed to execution through the maintained generator.

Editing creates a new draft version with a parent/root relationship. Approval belongs to a specific content hash, scenario version, context snapshot and mapping version. A superseded version cannot be newly approved or run. Failed model output can be reviewed into a separate draft with correction notes; it is not overwritten or retrospectively relabeled as an original model success.

The exported archive is a conventional Maven project. Under src/main/java, it separates API clients, configuration, constants, request/response models, database repositories, reporting helpers and step classes. Under src/test/java, BaseTest supplies lifecycle setup and LibraryWorkflowTest calls only step methods. Request construction, responses, assertions and database access stay outside the test body. Constants are generated into ApiConstants and LibraryConstants.

This organization follows the Booker API examples in the supplied REST Assured homework repository and the test-to-steps separation in the Playwright homework repository. Playwright is a design reference, not a runtime dependency. Generated code uses REST Assured, TestNG, Lombok, Hamcrest and Allure.

The uploaded-API generator reads operation schemas, parameters and named database mappings from the reviewed context. On November 18, an authored order suite exported through this path passed seven reference steps and caught a missing dispatch update in PostgreSQL. This verifies execution in a second domain. In a separate live Gemini trial, validation rejected two order drafts. Declaring the missing integer order ID in the second draft produced a separate reviewed export. Its single creation test compiled and passed against a local HTTP fixture. Two subsequent calls returned HTTP 503. An unchanged live order draft and AI detection of the dispatch defect remain unverified. The exported tests contain their scenario and evidence resources and can run independently of Neo4j; graph retrieval occurs during preparation and planning, not inside the test executable.

## Execution results, artifacts and feedback

The library service implements real persistence and catalog HTTP calls. Import creates or reuses a book; borrow creates an ACTIVE loan and adjusts inventory; return changes the loan to RETURNED and restores inventory. A separate defect variant intentionally omits the borrow stock decrement. The local vendor service supplies repeatable catalog responses, including a timeout case. Live Open Library access is configured separately and has not been verified in this revision.

For execution, the platform queues the approved test archive. The trusted local Node worker claims a job using its worker token, prepares isolated fixture data, starts a disposable test container and returns results. The runner validates the archive file list and uses a non-root user, read-only root filesystem, resource limits and an internal Docker network. It receives the runtime configuration it needs, not a model-generated shell command.

Each run has a UUID. HTTP requests and database assertions use that run identity. Named JDBC queries bind parameters and restrict rows to the current run. For example, book-by-id reads availableCopies and totalCopies; loan-by-id reads status; count mappings verify absence or duplication. Cleanup removes only the current run's data. Database permissions and run isolation have been exercised by integration checks.

Execution produces per-step status and evidence, failure details, a runner log and cleanup outcome. The application stores these with the generated archive. Artifacts carry SHA-256 hashes; integration and metrics scripts verify downloaded bytes against those hashes. Provider failures, validation failures and test failures remain distinct records. A FAILED test against the intentionally defective target is useful defect-detection evidence.

Completed jobs can be rated from one to five, with notes on what worked, what failed and what to improve. Feedback marked reusable can be retrieved for later jobs in the same project and workflow. It influences prompt context; it does not update model weights, train a model or automatically rewrite tests. No claim of learning improvement has been measured.

The metrics command reads paginated saved job history, verifies selected provider artifacts and exports a local Markdown report plus JSON/JSONL evidence. Its current model statistics cover scenario planning, not extraction calls. It separates raw accepted drafts, corrected drafts and execution origins. Missing cost, cache or historical timing data remains unknown. It makes no new provider calls.

## Verification and limits of the evidence

On November 8, the platform build passed 37 Java tests, the Node suite passed 17 contract/report tests, and the frontend TypeScript/production build passed. These are historical checks, not a claim that a fresh clone has been executed on another machine. Integration checks used real PostgreSQL, Neo4j, the library API, catalog stub and Docker execution; unit-test mocks were not substituted for those runtime checks.

| Check | Observed result |
| --- | --- |
| Reviewed fixture workflow | 17 steps passed with cleanup; editing required a new approval. |
| Seeded stock defect | The maintained suite detected expected stock 0 versus actual 1. |
| Catalog timeout | HTTP 504 and no partial book row verified by two steps. |
| Unedited Gemini scenario | Six steps compiled and passed, including ACTIVE and RETURNED database assertions. |
| Earlier corrected Gemini scenario | Nine steps passed; recorded separately from the rejected original response. |
| General candidate extraction | Read uploaded prose and retained source-backed candidates; incomplete outputs were preserved for review. |
| Conflicting policy sample | Model surfaced the disagreement; deterministic approval checks rejected opposing normalized claims even with an empty conflict list. |
| Graph and document integrity | Cross-project access, unreviewed exclusion, immutable source storage, idempotent retry and stale approvals checked. |
| Graph outage | HTTP 503 observed; failed import retained and recovered after Neo4j restart without duplicate facts. |
| History and artifacts | Two-page history, creation cutoff, invalid pagination input and artifact hashes checked. |

Three development scenario-planning calls are recorded: two raw drafts failed validation and one was accepted and executed unchanged. The report measured 52942 input tokens and 7008 output tokens across those calls. These are different prompts used during development, not independent repeated trials or a statistically meaningful quality estimate. Provider billing cost is unknown; a free-tier configuration is not billing evidence.

The unchanged six-step scenario used planning prompt v3. The later architecture-aware v4 prompt has not had another live planning trial. That six-step scenario omitted inventory and duplicate-operation checks despite the planning instructions. An early extraction returned only a subset of rules. Another extraction found dependencies and a contradiction but referenced DB-check nodes it omitted; that output was rejected, explicitly corrected during graph review and retained as a failed original. These outcomes show why source review and coverage evaluation remain necessary.

Outstanding work includes additional negative/concurrent cases, artifact retention, an independent reference suite and controlled repeated evaluation. The November 14 development update below records cancellation, worker recovery, catalog-error coverage and polling checks. Fresh installation on another machine with empty database volumes remains unverified. The app is a local academic prototype, not a multi-user hosted service.

## Reproduction and repository handoff

The repository includes source code, fixture contracts, generated-code templates, the Maven wrapper, npm lockfile, Compose configuration and integration scripts. The root README is the public entry point. This root-level report and the sanitized evidence under evidence/library-inventory are intended for GitHub and linked from the README. Private thesis notes, full provider outputs and generated run artifacts remain excluded through docs/, .artifacts/ and .tools/. Real credentials belong only in the ignored .env file. The example environment contains synthetic local defaults.

For a first local setup, install Docker Desktop with its Linux engine running and a supported Node runtime. Copy .env.example to .env only if no local configuration already exists. Then run npm ci, build the test image with docker compose build test-image, and start the stack with docker compose up --build -d --wait --wait-timeout 300. Run npm run worker in a separate terminal. Open http://127.0.0.1:5173.

For a reproducible demonstration without a provider key, prepare the maintained library scenario, inspect its source references, approve the version, generate the project and execute against the reference target. Run it against the seeded defect to inspect the failed inventory assertion. The catalog timeout workflow demonstrates an HTTP error combined with a database absence check.

For the imported-context path, upload fixtures/library-context/openapi.json and business-rules.md. Load fixture candidates, inspect and approve the graph, then use fixture planning. With the local Gemini key configured, candidate extraction and live planning can be requested explicitly. Do not assume a new live response will match the saved successful response; inspect its facts, questions and coverage before approving it.

Run npm test for contract/report checks. With Java 21 selected, run the Maven wrapper with verify for Java checks. The scripts smoke-m2-planning.mjs, smoke-m2-conflicts.mjs and smoke-m2.mjs cover the imported workflow, conflicts/history and graph outage/recovery respectively. The outage script briefly stops Neo4j, so run it after active jobs finish. npm run metrics rebuilds the local development report without model calls.

Before the manual GitHub upload, run npm run check:share and inspect git status --short. The check examines candidate paths, known private credential values, obvious key patterns, oversized files and local Markdown links. It is a focused preflight, not a complete security audit. No commit, remote change or push is performed by that command. This report is not ignored. The publication check also validates local links and checks the candidate set for known credential patterns; private notes remain excluded.

## Implementation references and evidence records

The main implementation entry points are GraphReviewService and GraphReviewBuilder for candidate/review handling; EvidenceConflicts for normalized claims; FoundationService and graph/*.cypher for projection and retrieval; ScenarioPrompt and provider adapters for planning; ContextGrounding and ScenarioValidator for validation; JobService for versions, approval, jobs and artifacts; ProjectGenerator for Java export; and runner/worker.mjs for real execution.

The exact scenario schema is contracts/scenario-v1.schema.json. Library API and business contracts live under fixtures/library-context. The export manifest is runner/templates/project-files.json. The services/platform database migrations describe application state and immutable records; the separate demo service owns the library schema.

The public example is inspectable without this development database. Local record IDs are retained in Appendix A for traceability.

The README attributes the supplied homework repositories used as layout references. It also records ideas adopted after reviewing all 17 READMEs in the local KIU AI-Powered Software Development course copy at revision a8ee15926e546232c4fa3b9014067c128fada33c. Those ideas include explicit acceptance criteria, provider usage logs, failure stages, audit evidence and honest treatment of missing metrics. Course sample applications were not copied into TestWeaver. Full file hashes and adoption decisions remain in local thesis notes.

Development used repository inspection, incremental implementation, automated tests and real integration runs with AI coding assistance. The results above refer to retained execution evidence. They should be distinguished from the later research question: whether graph-retrieved context improves test quality compared with a controlled baseline. That comparison still requires an independently defined benchmark and repeated trials.

## Model selection and feature design extensions

OpenRouter was added after the core M2 checks to avoid tying the application to one live model. Planning and extraction expose an explicit per-job model choice. The backend retrieves the public model catalog and filters it by advertised text output, JSON response support, context capacity and configured input/output token prices. The available catalog is not a promise of every model or an assessment of which model generates the best tests. Automatic or random model routers are not used.

Price ceilings default to zero for free-only use. The local configuration can explicitly permit inexpensive paid models, for example an input ceiling of USD 0.25 and an output ceiling of USD 1 per million tokens. Those values are token-rate limits, not a daily or per-job account budget. Each request repeats the ceilings in the routing policy, rejects request surcharges and disables fallback. An account/key spending limit should be configured separately before paid use. No OpenRouter inference was run because a key is not yet available.

The request selects providers with data collection disabled and requires support for the requested JSON parameter. These constraints can leave no usable endpoint even when a model appears in the catalog. The app reports the failure and does not relax price or privacy settings automatically. Successful response metadata records the requested model, returned model, upstream provider, response ID, usage and reported cost. Local HTTP tests cover routing settings, price/capability filtering, malformed/truncated output and absence of retries.

Feature architecture notes are now an explicit supported input through the existing Markdown/text import path. A reusable template asks for the call sequence, dependencies, database effects, transaction boundaries, rollback, retries, idempotency, asynchronous completion and unresolved questions. The library example includes explanatory prose and Mermaid sequence source. PDF or image diagrams are not interpreted in this revision.

Reviewed architecture facts use the same graph types and immutable citations as business rules. A new external-calls query retrieves CALLS relationships, and planning prompts now retain that evidence alongside rules and DB checks. A real integration check imported the architecture example, reviewed its catalog-call and timeout-rollback statements, and retrieved them from Neo4j with their source lines. A unit test verifies that those external-call facts reach the compact planning prompt.

Architecture documents may reveal test conditions missing from an endpoint contract, but this does not establish a coverage improvement by itself. The cumulative comparison below isolates the incremental value of business requirements and then architecture. Original model outputs, reviewer edits and executed coverage remain separate measures.

## Milestone 3 development update — November 14, 2026

The library prototype now supports queued and running cancellation, cleanup after an expired worker lease, startup health checks, and a reset command restricted to completed runs. A new ten-step generated scenario checks duplicate import identity/stock and catalog 404/502 failures with database absence assertions. Existing import/borrow/return and timeout workflows remain available.

Real Docker checks passed for the 17-step reference workflow, seeded inventory defect, two-step timeout, ten-step catalog scenario and repeated-run cleanup. Separate fault injections verified compilation-error classification, polling exhaustion after three attempts, delayed success after 23 attempts, queued/running cancellation, and removal of an orphan container, volume and run-owned rows after lease expiry. Old worker leases cannot submit completion. A separate paused-container check verified the actual 180-second execution deadline and subsequent cleanup. These are maintained development tests, not new AI-generated successes or controlled evaluation results.

Completed executions have a shareable JSON summary containing statuses, source identifiers, timings and hashes. Request/response bodies, assertion values, logs and free-text errors are omitted; original artifacts remain local for debugging. The worker redacts its configured credentials from execution reports and logs.

A separate live Open Library import and fixture cleanup passed. Its title differed from the deterministic stub, so the live check verifies connectivity and persistence without claiming the fixed metadata assertions apply to public responses. No AI provider was called during these checks. The code was tested as local changes on top of commit 7856fb6; no new commit was created.

Run `npm run demo` for the maintained execution sequence, `npm run test:integration` for fault checks too, and `npm run reset:run -- JOB_UUID` to retry one completed run's cleanup. Stop other workers before the test/demo scripts. The managed worker targets the library services. Other supported APIs use the downloadable Maven project. Interactive browser verification and a fresh-machine installation remain outstanding.

## Planned evaluation

The unit of comparison will be a feature tested against an independently specified reference implementation and seeded defects. Use the same feature and defect set under three cumulative input conditions:

1. **API specification only.**
2. **API specification + business requirements.**
3. **API specification + business requirements + architecture.**

The difference between conditions 2 and 3 estimates the incremental contribution of architecture when requirements are already available. These conditions measure added context, not the isolated benefit of Neo4j versus another storage technology. Neo4j remains the retrieval engine in all conditions; each condition may retrieve only facts grounded in its allowed input documents.

Hold the model ID/provider, prompt template except supplied context, generation/output budget, retry policy, temperature/seed where supported, API adapters, database-check capabilities, execution limits and reference/defect versions comparable. Every condition receives the same named database mappings and output fields, but must derive expected business outcomes from its permitted documentation. Exclude the maintained fixture's scenario and expected answers from baseline inputs. Do not switch models between conditions; analyze any later model comparison separately.

Primary outcome: the proportion of benchmark defects detected by original generated tests that compile, pass on the reference implementation, and fail through a relevant assertion on the defective implementation. Report invalid generation, compilation errors, infrastructure failures and false positives separately. Also measure independently scored requirement/assertion coverage, tokens, latency, observed cost when available and reviewer effort. Publish denominators, all attempts and variation across repeated trials; do not select only successful outputs.

Freeze benchmark requirements, expected assertions and defects before generation. Keep the development library example out of the held-out evaluation. Predefine repetitions, input limits, scoring and execution order; reset data between runs and balance condition order. Report raw output and reviewer-corrected output as separate populations, retaining correction notes and time spent. A corrected scenario cannot count as a raw-model success.

The comparison harness, independent benchmark and repeat-trial protocol are **not yet implemented or executed**. The [evaluation plan](evaluation/README.md) records the intended controls and remaining work. Architecture-context retrieval alone is implementation evidence, not a measured gain in coverage or defect detection.

## Appendix A: local evidence identifiers

Local evidence identifies the following runs. UUIDs locate records in this development database; they are not expected to exist in a new clone.

- Unedited Gemini planning job: 113c7800-5410-494d-9020-4ba6826f0ff3.
- Its generated-project job: 59eaa1b7-1439-4a7f-b7f9-e38124aebcf3.
- Its successful six-step execution: b2427b5d-b162-4d7e-a325-f88dd5341fb3.
- Successful 17-step M2 regression: 019ed86a-91a5-4fb7-a8b6-bc8bae38a9d3.
- Earlier corrected nine-step execution: 2597b03e-bd13-4a41-9f70-2debb6e9790c.
- Rejected conflicting-document extraction: 0ffb1a04-70ea-4b13-b444-3231a9c25c1b.
- Its explicitly reviewed graph snapshot: review-ff102ead-e8e4-419a-aa10-afe3e089dd75.

These IDs only resolve in the original local database. For repository review, use the [sanitized files and provenance](evidence/library-inventory/README.md) instead. No credentials or full private prompts are required to inspect them.
