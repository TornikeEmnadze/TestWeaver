# Planned evaluation

Research question: does adding reviewed business requirements and architecture to an API specification improve the defect-detection effectiveness of AI-generated backend end-to-end tests?

## Input conditions

| Condition | Input documents |
| --- | --- |
| A | API specification only |
| B | API specification + business requirements |
| C | API specification + business requirements + architecture |

The B-to-C comparison measures architecture's incremental contribution. It does not measure Neo4j versus another retrieval backend. All conditions use Neo4j, with only facts derived from their allowed documents. Additional business rules must not leak into condition A through fixture candidates, feedback, hidden expected values or another condition's graph snapshot.

## Controls

Hold the model/provider, prompt template except input context, token budget, output format, retry policy and sampling settings comparable. Use identical named database-check capabilities, API adapters, execution limits, reference implementation and defect versions. Query names and output fields are capabilities; expected business outcomes must come from permitted documents. Record the exact model, prompt version, source hashes, committed code revision and execution date for every trial. Evaluate alternative models separately.

Freeze an independent benchmark and scoring rubric before generation. Predefine repetitions, maximum input size, order balancing and reset procedures. Do not use the maintained development scenario as an answer key in model inputs or count this tuned library example as held-out evidence.

## Outcomes

- Primary: proportion of benchmark defects detected by original generated tests that compile, pass on the reference implementation and fail with a relevant assertion on the defective implementation.
- Report raw schema validity, compilation success, reference false positives and infrastructure failures separately. A runner error is not a detected defect.
- Score requirement/assertion coverage against independently written expectations, not against the model's own descriptions.
- Measure token use, latency, reported cost when available, and correction effort. Unknown cost is not zero.
- Retain every attempt and report denominators and variation across repeated trials. Raw and reviewer-corrected outputs are separate populations.

## Current status

The comparison harness, held-out benchmark and repeat-trial protocol are not implemented or executed. [Published development evidence](../evidence/library-inventory/README.md) demonstrates the pipeline and a maintained fixture detecting a defect; it does not establish an advantage for any input condition. The raw six-step AI draft was executed only against the reference service.

`npm run metrics` summarizes saved development job evidence without making model calls. Full reports stay in ignored local directories. `npm run check:evidence` validates the small public example without a database or provider key. See [the progress report](../SummeryOfProgress.md) for implementation details and limitations.
