package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ApiGenerationTest {
    static final Path FIXTURES = Path.of("../../fixtures/orders-api");
    final ObjectMapper json = new ObjectMapper();

    static List<DocumentParser.Document> documents() throws Exception {
        List<DocumentParser.Document> result = new ArrayList<>();
        for (String file : List.of("openapi.json", "requirements.md", "architecture.md", "checks.db.json"))
            result.add(new DocumentParser.Document(file, file.endsWith(".db.json") ? "DB_MAPPINGS" : file.endsWith(".json") ? "OPENAPI" : "MARKDOWN", Files.readString(FIXTURES.resolve(file))));
        return result;
    }

    @Test void preservesContractSchemasAndMappingsThroughGraphReview() throws Exception {
        var parsed = new DocumentParser(json).parse("orders-test", documents());
        ObjectNode review = json.createObjectNode();
        review.putArray("nodes"); review.putArray("edges"); review.putArray("conflicts");
        Map<String, GraphReviewBuilder.Source> sources = new HashMap<>();
        for (var source : parsed.documents()) sources.put(source.id(), new GraphReviewBuilder.Source(source.id(), source.sha256(), source.body()));
        JsonNode approved = new GraphReviewBuilder(json).build("orders-test", "review-orders", json.readTree(parsed.snapshot().json()), review, sources);
        JsonNode operation = approved.path("nodes").findValues("id").isEmpty() ? null : approved.path("nodes").get(1);
        assertNotNull(operation);
        JsonNode contract = json.readTree(operation.path("contractJson").asText());
        assertEquals("object", contract.at("/requestBody/content/application~1json/schema/type").asText());
        assertTrue(approved.toString().contains("mappingJson"));
        assertTrue(approved.toString().contains("APPROVED"));
    }

    @Test void acceptsYamlSwaggerAndGeneratesStableIdsWhenAbsent() throws Exception {
        String yaml = """
                swagger: '2.0'
                info: {title: Widgets, version: '1'}
                basePath: /v1
                paths:
                  /widgets:
                    post:
                      parameters:
                        - {in: body, name: payload, schema: {type: object}}
                      responses:
                        '201': {description: Created}
                """;
        var parsed = new DocumentParser(json).parse("widgets", List.of(new DocumentParser.Document("api.yaml", "OPENAPI", yaml)));
        var operation = parsed.snapshot().nodes().get(1);
        assertEquals("/v1/widgets", operation.get("path"));
        assertTrue(((String)operation.get("id")).startsWith("post-"));
        assertTrue(json.readTree((String)operation.get("contractJson")).has("requestBody"));
        assertThrows(Exception.class, () -> ApiContract.read("openapi: 3.1.0\nopenapi: 3.0.3"));
        assertThrows(IllegalArgumentException.class, () -> ApiContract.mapping(json.readTree("{\"sql\":\"DELETE FROM orders\",\"parameters\":[]}")));
    }

    @Test void exportedProjectUsesContractOperationsAndRejectsUnknownParameters() throws Exception {
        var parsed = new DocumentParser(json).parse("orders-test", documents());
        ArrayNode context = json.createArrayNode();
        for (var node : parsed.snapshot().nodes()) if (node.get("kind").equals("Operation")) {
            ObjectNode bundle = context.addObject().put("operationId", (String)node.get("id"));
            bundle.set("operation", json.valueToTree(node));
            ArrayNode nodes = bundle.putArray("db-checks").addObject().putArray("nodes");
            for (var mapping : parsed.snapshot().nodes()) if (mapping.get("kind").equals("DbCheck")) nodes.add(json.valueToTree(mapping));
        }
        ObjectNode scenario = (ObjectNode)json.readTree(Files.readString(FIXTURES.resolve("scenario.json")));
        new ScenarioValidator().validate(scenario);
        scenario.putObject("approval").put("status", "APPROVED");
        Map<String, String> files = new ProjectGenerator(json).files(scenario, json.createArrayNode(), context);
        String test = files.get("src/test/java/dev/testweaver/generated/tests/ApiWorkflowTest.java");
        assertTrue(test.contains("steps.performSubmit();"));
        assertFalse(test.contains("RestAssured"));
        assertFalse(test.contains("\""));
        assertFalse(files.values().toString().contains("borrowBook"));
        assertTrue(files.get("src/main/resources/contracts.json").contains("X-Request-ID"));
        assertEquals(files, new ProjectGenerator(json).unzip(new ProjectGenerator(json).zip(files)));
        ((ObjectNode)scenario.at("/steps/0/parameters")).putObject("header.unknown").put("valueType", "string").put("literal", "x");
        assertThrows(IllegalArgumentException.class, () -> new ProjectGenerator(json).files(scenario, json.createArrayNode(), context));
    }
}
