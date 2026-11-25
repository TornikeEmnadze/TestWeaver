package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;

final class ApiProjectGenerator {
    static final String VERSION = "openapi-java-v1";
    private final ObjectMapper json;
    ApiProjectGenerator(ObjectMapper json) { this.json = json; }

    Map<String, String> files(JsonNode scenario, JsonNode feedback, JsonNode context) throws Exception {
        ApiContract.validate(scenario, context, json);
        Map<String, String> files = new LinkedHashMap<>();
        String root = ProjectGenerator.ROOT;
        files.put("pom.xml", SeedSnapshot.resource("templates/project/pom.xml").replace("library-suite", "api-suite"));
        files.put(".gitignore", SeedSnapshot.resource("templates/gitignore.template"));
        files.put(root + "steps/ApiSteps.java", SeedSnapshot.resource("templates/api/ApiSteps.java"));
        files.put(root + "reporting/ExecutionReport.java", SeedSnapshot.resource("templates/project/" + root + "reporting/ExecutionReport.java")
                .replace("stub-v1", "configured-api"));
        files.put(ProjectGenerator.SCENARIO, scenario.toPrettyString());
        files.put(ProjectGenerator.FEEDBACK, feedback.toPrettyString());
        files.put(ProjectGenerator.GRAPH, context.toPrettyString());
        ObjectNode contracts = json.createObjectNode();
        for (var entry : ApiContract.operations(context).entrySet()) {
            JsonNode source = entry.getValue();
            ObjectNode operation = contracts.putObject(entry.getKey());
            operation.put("method", source.path("method").asText()).put("path", source.path("path").asText());
            operation.set("contract", json.readTree(source.path("contractJson").asText()));
        }
        files.put("src/main/resources/contracts.json", contracts.toPrettyString());
        files.put("src/main/resources/db-checks.json", ApiContract.mappings(json, context).toPrettyString());
        StringBuilder constants = new StringBuilder("""
                package dev.testweaver.generated.data;

                public final class SuiteConstants {
                    private SuiteConstants() {}
                    public static final String SCENARIO_RESOURCE = "/scenario.json";
                    public static final String CONTRACT_RESOURCE = "/contracts.json";
                    public static final String MAPPING_RESOURCE = "/db-checks.json";
                """);
        StringBuilder steps = new StringBuilder("""
                package dev.testweaver.generated.steps;

                import static dev.testweaver.generated.data.SuiteConstants.*;

                public final class WorkflowSteps extends ApiSteps {
                """);
        StringBuilder test = new StringBuilder("""
                package dev.testweaver.generated.tests;

                import dev.testweaver.generated.steps.WorkflowSteps;
                import org.testng.annotations.*;
                import static dev.testweaver.generated.data.SuiteConstants.*;

                public class ApiWorkflowTest {
                    private final WorkflowSteps steps = new WorkflowSteps();

                    @AfterClass(alwaysRun = true)
                    public void saveResults() throws Exception { steps.saveReport(); }
                """);
        Map<String, Integer> indexes = new LinkedHashMap<>();
        Set<String> methods = new HashSet<>();
        int index = 0;
        for (JsonNode step : scenario.path("steps")) {
            String id = step.path("id").asText();
            String method = "perform" + Arrays.stream(id.split("[^A-Za-z0-9]+")).filter(part -> !part.isEmpty())
                    .map(part -> Character.toUpperCase(part.charAt(0)) + part.substring(1)).reduce("", String::concat);
            if (!methods.add(method)) throw new IllegalArgumentException("Step IDs produce duplicate Java method names.");
            String prefix = "STEP_" + index;
            constants.append("    public static final int ").append(prefix).append("_INDEX = ").append(index).append(";\n");
            constants.append("    public static final String ").append(prefix).append("_TEST = ").append(json.writeValueAsString("test" + method)).append(";\n");
            List<String> dependencies = new ArrayList<>();
            for (JsonNode dependency : step.path("dependsOn")) {
                Integer previous = indexes.get(dependency.asText());
                if (previous == null) throw new IllegalArgumentException("A dependency must precede its consumer.");
                dependencies.add("STEP_" + previous + "_TEST");
            }
            test.append("\n    @Test(priority = ").append(prefix).append("_INDEX");
            if (!dependencies.isEmpty()) test.append(", dependsOnMethods = {").append(String.join(", ", dependencies)).append("}");
            test.append(")\n    public void test").append(method).append("() throws Exception {\n        steps.").append(method).append("();\n    }\n");
            steps.append("\n    public void ").append(method).append("() throws Exception {\n        execute(").append(prefix).append("_INDEX);\n    }\n");
            indexes.put(id, index++);
        }
        files.put(root + "data/SuiteConstants.java", constants.append("}\n").toString());
        files.put(root + "steps/WorkflowSteps.java", steps.append("}\n").toString());
        files.put("src/test/java/dev/testweaver/generated/tests/ApiWorkflowTest.java", test.append("}\n").toString());
        files.put("README.md", """
                # Generated API tests

                This Maven project was generated from an approved TestWeaver scenario and retrieved Neo4j context.
                Test methods call named step methods. ApiSteps sends REST Assured requests and verifies the saved
                scenario using contract metadata. The resources include the original evidence and selected assertions.

                Use Java 21 and Maven. Set TEST_BASE_URL to your test deployment, then run mvn test.
                TEST_BASE_URL supplies the server origin. Operation paths include any Swagger basePath.
                For OpenAPI servers with a path prefix, include that prefix in TEST_BASE_URL.

                Configure TEST_BEARER_TOKEN for bearer authentication, or TEST_HEADERS as a JSON object
                of required headers (including API keys). Obtain OAuth tokens outside this suite.
                Review the exported contracts.json security definitions before supplying credentials.

                For database steps set TEST_DB_URL (a PostgreSQL JDBC URL), TEST_DB_USER and TEST_DB_PASSWORD.
                Use a read-only database role. Each named query comes from the uploaded, reviewed mapping file.
                Parameters are bound in the mapping's array order. Cast UUID parameters explicitly in SQL, e.g. CAST(? AS uuid).
                A mapping must return one row; use count(*) or another aggregate to check absence.
                Runtime queries use read-only transactions and bounded query timeouts.

                Run this against data you intend to test. Cleanup is performed only by explicit scenario operations.
                The generated suite does not assume a reset API or remove arbitrary application records.
                Results are written to target/results.json with per-step outcomes; TestNG reports are under target/surefire-reports.
                Inspect local artifacts before sharing because scenarios and responses may contain application data.

                Supported runtime inputs are JSON bodies (including nested objects and arrays), path/query/header/cookie
                parameters, typed extraction, equals/exists/absent assertions, and named PostgreSQL checks with bounded polling.
                Uploaded contracts can describe capabilities beyond this runtime. Review unresolved questions and validation
                errors before approving a scenario.
                """);
        return files;
    }
}
