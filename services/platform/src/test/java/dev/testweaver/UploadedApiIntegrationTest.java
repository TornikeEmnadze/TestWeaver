package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.http.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "TESTWEAVER_INTEGRATION", matches = "true")
class UploadedApiIntegrationTest {
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;

    @TestConfiguration
    static class ProviderConfig {
        @Bean ScenarioProvider orderTestProvider(ObjectMapper json) {
            return new ScenarioProvider() {
                public String name() { return "contract-test"; }
                public boolean available() { return true; }
                public Result generate(Request input) throws Exception {
                    ObjectNode prompt = ScenarioPrompt.input(json, input);
                    assertEquals("api-contract", input.workflow());
                    assertEquals("Verify dispatch is persisted before deleting the order", input.objective());
                    assertFalse(prompt.has("executionProfile"));
                    assertTrue(prompt.toString().contains("Dispatch commits the status"));
                    assertTrue(prompt.toString().contains("requestBody"));
                    assertFalse(ScenarioPrompt.instructions(input).contains("borrowBook"));
                    ObjectNode body = (ObjectNode)json.readTree(Files.readString(ApiGenerationTest.FIXTURES.resolve("scenario.json")));
                    body.set("sourceRefs", prompt.path("sourceCatalog"));
                    ArrayNode refs = json.createArrayNode();
                    prompt.path("sourceCatalog").forEach(source -> refs.add(source.path("id").asText()));
                    replaceRefs(body, refs);
                    return new Result(body, json.createObjectNode().put("provider", "contract-test").put("liveCall", false).put("model", "authored-orders-regression"));
                }
            };
        }
        private static void replaceRefs(JsonNode node, ArrayNode refs) {
            if (node.isObject()) {
                if (node.has("sourceRefs") && !node.has("schemaVersion")) ((ObjectNode)node).set("sourceRefs", refs);
                node.forEach(child -> replaceRefs(child, refs));
            } else if (node.isArray()) node.forEach(child -> replaceRefs(child, refs));
        }
    }

    @Test void importsReviewsRetrievesPlansApprovesAndDownloadsAnUnrelatedApi() throws Exception {
        String project = "orders-" + UUID.randomUUID().toString().substring(0, 8);
        JsonNode imported = post("/projects/" + project + "/imports", Map.of("documents", ApiGenerationTest.documents()));
        String base = "/projects/" + project + "/snapshots/" + imported.path("snapshotId").asText();
        JsonNode inspected = get(base + "/graph");
        Map<String, String> documents = new HashMap<>();
        for (JsonNode node : inspected.path("nodes")) if (node.path("kind").asText().equals("SourceDocumentVersion"))
            documents.put(node.path("name").asText(), node.path("id").asText());
        ObjectNode review = (ObjectNode)get(base + "/review").path("review");
        ArrayNode nodes = (ArrayNode)review.path("nodes"), edges = (ArrayNode)review.path("edges");
        nodes.add(fact("dispatch-rule", documents.get("architecture.md"), 2).put("kind", "BusinessRule"));
        edges.add(fact("dispatch-rule-applies", documents.get("architecture.md"), 2).put("type", "APPLIES_TO").put("from", "dispatch-rule").put("to", "dispatchOrder"));
        edges.add(fact("dispatch-rule-check", documents.get("architecture.md"), 4).put("type", "VERIFIED_BY").put("from", "dispatch-rule").put("to", "order-state"));
        nodes.add(fact("delete-rule", documents.get("requirements.md"), 5).put("kind", "BusinessRule"));
        edges.add(fact("delete-rule-applies", documents.get("requirements.md"), 5).put("type", "APPLIES_TO").put("from", "delete-rule").put("to", "deleteOrder"));
        edges.add(fact("delete-rule-check", documents.get("architecture.md"), 4).put("type", "VERIFIED_BY").put("from", "delete-rule").put("to", "order-count"));
        for (String operation : List.of("inspectOrder", "dispatchOrder", "deleteOrder"))
            edges.add(fact("requires-" + operation, documents.get("architecture.md"), 3).put("type", "REQUIRES").put("from", operation).put("to", "submitOrder"));
        JsonNode approved = post(base + "/reviews", review);
        assertEquals("READY", approved.path("importStatus").asText());
        JsonNode plan = post("/projects/" + project + "/plans", Map.of("snapshotId", approved.path("snapshotId").asText(), "workflow", "api-contract",
                "objective", "Verify dispatch is persisted before deleting the order", "provider", "contract-test",
                "operations", List.of("inspectOrder", "dispatchOrder", "deleteOrder")));
        assertTrue(plan.has("scenarioId"), () -> plan + " " + get("/jobs/" + plan.path("jobId").asText()));
        String scenarioId = plan.path("scenarioId").asText();
        JsonNode scenario = get("/scenarios/" + scenarioId);
        assertEquals("uploaded-api", scenario.path("body").path("environmentRef").asText());
        assertTrue(scenario.path("body").path("fixtures").isEmpty());
        post("/scenarios/" + scenarioId + "/approve", Map.of("contentHash", scenario.path("content_sha256").asText()));
        JsonNode generated = post("/scenarios/" + scenarioId + "/generate", Map.of());
        JsonNode job = get("/jobs/" + generated.path("jobId").asText());
        assertEquals("PASSED", job.path("status").asText());
        assertEquals("openapi-java-v1", job.path("result").path("generatorVersion").asText());
        for (JsonNode artifact : job.path("artifacts")) if (artifact.path("name").asText().equals("tests.zip")) {
            byte[] zip = http.getForObject("/api/artifacts/" + artifact.path("id").asText(), byte[].class);
            Map<String, String> files = new ProjectGenerator(json).unzip(zip);
            Path output = Path.of("target/uploaded-api-project");
            for (var file : files.entrySet()) {
                Path path = output.resolve(file.getKey());
                Files.createDirectories(path.getParent());
                Files.writeString(path, file.getValue());
            }
            assertTrue(files.get(ProjectGenerator.GRAPH).contains("mappingJson"));
        }
        var run = http.postForEntity("/api/scenarios/" + scenarioId + "/runs", Map.of("target", "reference"), JsonNode.class);
        assertEquals(HttpStatus.BAD_REQUEST, run.getStatusCode());
        assertTrue(run.getBody().path("message").asText().contains("Download"));
    }

    private ObjectNode fact(String id, String document, int line) {
        return json.createObjectNode().put("id", id).put("statement", "Reviewed order requirement " + id)
                .put("documentId", document).put("lineStart", line).put("lineEnd", line);
    }
    private JsonNode get(String path) {
        var response = http.getForEntity("/api" + path, JsonNode.class);
        assertEquals(HttpStatus.OK, response.getStatusCode(), () -> String.valueOf(response.getBody()));
        return response.getBody();
    }
    private JsonNode post(String path, Object body) {
        var response = http.postForEntity("/api" + path, body, JsonNode.class);
        assertTrue(response.getStatusCode().is2xxSuccessful(), () -> path + ": " + response.getBody());
        return response.getBody();
    }
}
