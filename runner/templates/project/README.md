# Library API tests

Java 21, Maven 3.9+, TestNG, REST Assured, Lombok, Hamcrest, Allure and PostgreSQL JDBC.

## Layout

- `src/main/java/dev/testweaver/generated/api/client`: HTTP request specification and library endpoints.
- `src/main/java/dev/testweaver/generated/data/models`: Lombok request and response models.
- `src/main/java/dev/testweaver/generated/data`: API and workflow constants.
- `src/main/java/dev/testweaver/generated/steps`: requests, responses, HTTP/database assertions and reporting.
- `src/main/java/dev/testweaver/generated/db`: named JDBC queries and typed persisted state.
- `src/main/java/dev/testweaver/generated/reporting`: TestWeaver step evidence.
- `src/main/java/dev/testweaver/generated/utils`: bounded polling.
- `src/main/resources`: default connection settings and approved SQL mappings.
- `src/test/java/dev/testweaver/generated/runners`: TestNG BaseTest setup and teardown.
- `src/test/java/dev/testweaver/generated/tests`: LibraryWorkflowTest; each test body calls a step method.
- `src/test/resources`: approved scenario, graph evidence and prior feedback.

Open `LibraryWorkflowTest.java` to read the workflow. Follow its calls into `LibrarySteps.java` for request builders, responses and assertions. Workflow values and expected results are in `LibraryConstants.java`; HTTP paths and headers are in `ApiConstants.java`. The scenario JSON records provenance; it is not interpreted to run the tests.

## Run

Import the root `pom.xml` as a Maven project in your IDE. Start the demo library with its deterministic catalog stub and PostgreSQL database. Set these environment variables in the Maven process or IDE run configuration:

| Variable | Value |
| --- | --- |
| `RUN_ID` | A fresh UUID for this run |
| `DB_PASSWORD` | Password for the SELECT-only assertion account |
| `API_BASE_URL` | Optional override; default `http://127.0.0.1:8081` |
| `DB_JDBC_URL` | Optional override; default `jdbc:postgresql://127.0.0.1:5434/demo_library` |
| `DB_USER` | Optional override; default `library_assertions` |

The defaults are in `src/main/resources/test.properties`. No credentials are included. Run `mvn test`; Maven downloads dependencies on the first run. Results are written to `target/results.json`, `target/surefire-reports` and `target/allure-results`.

These tests do not need the TestWeaver platform or Neo4j to execute. They do need the library API and database. Use the local stub, which supplies the metadata expected by the scenario.

## Cleanup and evidence

A trusted fixture client must call `DELETE /fixtures/{RUN_ID}` with `X-Fixture-Token` after execution, including failed tests. The TestWeaver worker handles this automatically; the fixture token is deliberately excluded from this project. Clean up before reusing the demo ISBN in another run.

The approved scenario and evidence describe the original generated code. If you edit the exported Java, those approval records no longer cover your changes. Feedback records prior reviews; it does not alter assertions automatically. Check the source job in TestWeaver for the scenario's provider and revision history.
