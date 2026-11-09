# Scenario contract 1.0

`scenario-v1.schema.json` is authoritative. Run `npm test` and `npm run validate:examples` at the repository root. JSON Schema validates structure; `validate.mjs` additionally checks source references, variable types/order, unique steps, dependency order, bounded polling and approval hashes. The schema does not execute scenarios or prove their business correctness.

Sources reference immutable document versions by SHA-256 plus inclusive 1-based line ranges or JSON Pointer. All supported assertions carry source IDs. Graph retrieval uses the compact form `documentId:Lstart-Lend@sha256`; planning resolves retrieved evidence into the scenario's source catalog.

The contract supports simple `$.field[0].field` paths, without scripts or expression evaluation. DB checks name an approved mapping; inline SQL is rejected. Decimal literals are exact strings, integers are within JavaScript's exact range, and explicit null is distinct from the `absent` assertion. The schema includes typed integer add/subtract. The current layered Java generator supports a narrower library-specific subset: known top-level model fields, equals assertions and literal/variable bindings. Unsupported constructs fail generation explicitly.

Approval hashes canonical content excluding approval metadata. The platform binds a retrieved graph bundle to a new draft, checks the expected hash on approval and requires that approved hash before export or execution. Checked-in fixtures remain drafts with placeholder retrieval references. Library execution uses the fixed `library-mappings-v1` mapping; configurable mapping review is later work.

The contract omits nested request objects, arbitrary authentication fields and inline fixture code. Add contract support explicitly and version incompatible changes; do not silently accept unsupported constructs.

The contract reserves detailed run states, including PREPARING, COMPILING and CANCELLED. The current job implementation uses QUEUED → RUNNING → PASSED/FAILED/ERROR/TIMED_OUT. FAILED means an assertion failed; ERROR means generation, configuration or infrastructure failure. Separate compile progress and cancellation are not implemented.
