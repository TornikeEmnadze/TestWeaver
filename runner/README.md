# Test runner

The trusted worker executes approved generated projects in disposable Docker containers. Test containers receive only demo credentials and test artifacts. They have no Docker socket, host workspace or platform database access.

Build with `docker compose build test-image`, then start the host worker with `npm run worker`. The worker reads local credentials from `.env` and polls the platform. Use Ctrl+C to stop it after jobs finish.

Generated projects use Java 21, REST Assured, TestNG and PostgreSQL JDBC. Exported ZIPs include environment-variable instructions and can run with `mvn test` outside TestWeaver. Test execution needs no platform or Neo4j connection. A trusted fixture client must clean up the run data afterward.

The current generator emits separate clients, models, steps, repositories and explicit test methods. The worker uses image `testweaver-tests:0.3` and validates the files against `templates/project-files.json` before execution. Earlier generated layouts are unsupported; generate a new project from an approved scenario before running it. Saved artifacts remain available for inspection.

Jobs retain the queued archive, results and runner logs. Running jobs accept cancellation requests. After a five-minute lease expires, the next worker claims cleanup before starting another execution; old leases cannot submit results. Use `npm run worker:check` for startup checks and `npm run reset:run -- JOB_UUID` to retry cleanup for a completed run without deleting its evidence. Detailed design and thesis notes are kept in the local, Git-ignored `docs/` directory.
