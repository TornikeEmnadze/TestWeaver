# Feature design

Replace the prompts below with the behavior of one feature, then upload this Markdown file with the relevant OpenAPI JSON. Keep operation IDs consistent with that contract. Mark undecided behavior as an open question; do not fill gaps with guesses.

## Scope and operations

Name the feature, its purpose and the exact operation IDs. State what is outside this feature. Identify the design version and whether it describes implemented behavior or a proposed change.

## Preconditions and dependency order

For each operation, list required earlier operations and which identifiers or values they produce. Describe ownership, authorization and initial-state requirements.

## Request flow and components

Describe the sequence of service calls and external dependencies. A Mermaid sequence diagram may accompany the prose. Explain what each arrow means and which responses are synchronous, asynchronous or optional.

## Database effects and invariants

State which records and fields change, their before/after values and the transaction boundary. Specify invariants that must hold after success and failure. Refer to approved named DB mappings where available; otherwise record the missing mapping as an open question. Do not include credentials.

## Errors retries and duplicate requests

Describe expected status codes, rollback behavior, retries, idempotency keys and duplicate-call behavior. Distinguish an initial request from a repeated one. Explain what must not be created or changed after failure.

## Asynchronous completion

If there are queues, events or background jobs, state the observable completion condition, supported check, expected deadline and polling interval. If the feature is synchronous, say so explicitly.

## Test data and isolation

Describe synthetic inputs, required fixtures, run ownership and cleanup. Separate deterministic stubs from live external services.

## Open questions and conflicting sources

List unresolved design decisions and disagreements with the API contract or business rules. Cite the conflicting sections. Identify which source is authoritative only when that decision has actually been made.
