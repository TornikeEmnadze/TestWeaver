package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
class FixtureScenarioProvider implements ScenarioProvider {
    private final ObjectMapper json;
    FixtureScenarioProvider(ObjectMapper json) { this.json=json; }
    public String name() { return "fixture"; }
    public boolean available() { return true; }
    public Result generate(Request input) throws Exception {
        long started=System.nanoTime();
        Set<String> rules=new HashSet<>(), dependencies=new HashSet<>(), checks=new HashSet<>();
        Map<String,JsonNode> facts=new HashMap<>();
        for (JsonNode context : input.context()) {
            for (String query : List.of("rules","prerequisites","db-checks","producers")) for (JsonNode path : context.path(query)) {
                for (JsonNode node : path.path("nodes")) {
                    facts.put(node.path("id").asText(),node);
                    if (node.path("kind").asText().equals("BusinessRule")) rules.add(node.path("id").asText());
                    if (node.path("kind").asText().equals("DbCheck")) checks.add(node.path("id").asText());
                }
                for (JsonNode edge : path.path("edges")) if (edge.path("type").asText().equals("REQUIRES")) dependencies.add(edge.path("from").asText()+">"+edge.path("to").asText());
            }
        }
        List<String> required=input.workflow().equals("vendor-timeout") ? List.of("vendor-timeout") : List.of("import-metadata","borrow-stock","return-once","borrow-idempotency");
        if (!rules.containsAll(required)) throw new IllegalArgumentException("Fixture planning requires reviewed rules: "+required);
        if (input.workflow().equals("library-cycle") && (!dependencies.containsAll(Set.of("borrowBook>createMember","borrowBook>importBook","returnLoan>borrowBook"))
                || !checks.containsAll(Set.of("book-by-id","loan-by-id","loan-count-by-book")) )) throw new IllegalArgumentException("Review the library prerequisites and database-check relationships before fixture planning.");
        if (input.workflow().equals("vendor-timeout") && !checks.contains("book-count-by-isbn")) throw new IllegalArgumentException("Review the no-partial-book DB mapping first.");
        String hash=SeedSnapshot.sha256(SeedSnapshot.resource("library/business-rules.md"));
        JsonNode source=facts.get(required.getFirst());
        for (String rule : required) if (!hash.equals(facts.get(rule).path("sourceSha256").asText()) || !source.path("documentId").equals(facts.get(rule).path("documentId")))
            throw new IllegalArgumentException("Fixture planner only supports the unchanged library rules document. Choose a live provider or author a scenario for other requirements.");
        ObjectNode body=(ObjectNode)json.readTree(SeedSnapshot.resource("library/"+input.workflow()+".json"));
        ((ObjectNode)body.path("sourceRefs").get(0)).put("documentVersionId",source.path("documentId").asText());
        body.put("projectId",input.project()).put("contextSnapshotId",input.snapshot()).put("graphSnapshotId",input.snapshot()).put("generationMode","CONTEXT_ENRICHED");
        ObjectNode metadata=json.createObjectNode().put("provider","fixture").put("model","library-scenarios-v1")
                .put("promptVersion","fixture-planning-v1").put("liveCall",false).put("latencyMs",(System.nanoTime()-started)/1_000_000);
        metadata.set("requiredRules",json.valueToTree(required)); metadata.set("usedDependencies",json.valueToTree(new TreeSet<>(dependencies)));
        metadata.putObject("usage").put("inputTokens",0).put("outputTokens",0);
        return new Result(body,metadata);
    }
}
