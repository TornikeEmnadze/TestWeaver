package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.networknt.schema.*;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
class ScenarioValidator {
    private final Schema schema;
    ScenarioValidator() throws Exception {
        schema=SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(SeedSnapshot.resource("contracts/scenario-v1.schema.json"),InputFormat.JSON);
    }
    void validate(JsonNode body) throws Exception {
        if (body.toString().length()>250000) throw bad("Scenario exceeds 250 KB.");
        var errors=schema.validate(body.toString(),InputFormat.JSON);
        if (!errors.isEmpty()) throw bad("Scenario schema: " + errors.stream().limit(5).map(error -> error.getInstanceLocation()+" "+error.getMessage()).toList());
        Set<String> sources=new HashSet<>(), seen=new HashSet<>(), available=new HashSet<>();
        Map<String,String> types=new HashMap<>();
        for (JsonNode source : body.path("sourceRefs")) {
            if (!sources.add(source.path("id").asText())) throw bad("Duplicate source ID.");
            if (source.path("locator").path("lineStart").asInt()>source.path("locator").path("lineEnd").asInt()) throw bad("Reversed source line range.");
        }
        for (JsonNode variable : body.path("variables")) {
            String name=variable.path("name").asText(), type=variable.path("valueType").asText();
            if (types.putIfAbsent(name,type)!=null) throw bad("Duplicate variable: "+name);
            if (variable.has("initial")) {
                if (!type.equals(variable.path("initial").path("valueType").asText())) throw bad("Variable initial type mismatch.");
                available.add(name);
            }
        }
        for (JsonNode step : body.path("steps")) {
            String id=step.path("id").asText();
            if (seen.contains(id)) throw bad("Duplicate step: "+id);
            for (JsonNode dependency : step.path("dependsOn")) if (!seen.contains(dependency.asText())) throw bad("Unresolved or forward step dependency.");
            for (String field : List.of("parameters","body","sourceRefs")) bindings(step.path(field),available,types,sources,field.equals("sourceRefs"));
            for (JsonNode extraction : step.path("extract")) {
                String name=extraction.path("variable").asText();
                if (!extraction.path("valueType").asText().equals(types.get(name)) || !available.add(name)) throw bad("Undeclared, mismatched or reassigned variable: "+name);
            }
            for (String field : List.of("assertions","check")) bindings(step.path(field),available,types,sources,false);
            if (step.path("type").asText().equals("poll") && step.path("intervalMs").asInt()>step.path("timeoutMs").asInt()) throw bad("Poll interval exceeds timeout.");
            seen.add(id);
        }
        if (!body.path("contextSnapshotId").equals(body.path("graphSnapshotId"))) throw bad("Context and graph snapshots differ.");
        JsonNode approval=body.path("approval");
        if (approval.path("status").asText().equals("APPROVED")) {
            for (JsonNode question : body.path("unresolvedQuestions")) if (question.path("required").asBoolean()) throw bad("Required questions block approval.");
            if (!approval.path("scenarioVersion").equals(body.path("version")) || !approval.path("contextSnapshotId").equals(body.path("contextSnapshotId"))
                    || !approval.path("contentSha256").asText().equals(JobService.scenarioHash(body))) throw bad("Approval is stale or content changed.");
        }
    }
    private void bindings(JsonNode node, Set<String> available, Map<String,String> types, Set<String> sources, boolean refs) {
        if (refs) for (JsonNode ref : node) if (!sources.contains(ref.asText())) throw bad("Unknown source reference: "+ref.asText());
        if (node.has("literal") && node.has("valueType")) return;
        if (node.has("fromVariable") && !available.contains(node.path("fromVariable").asText())) throw bad("Unresolved variable: "+node.path("fromVariable").asText());
        if (node.has("leftVariable") && (!available.contains(node.path("leftVariable").asText()) || !"integer".equals(types.get(node.path("leftVariable").asText())))) throw bad("Arithmetic needs an available integer variable.");
        if (node.isObject()) node.fields().forEachRemaining(entry -> bindings(entry.getValue(),available,types,sources,entry.getKey().equals("sourceRefs")));
        else if (node.isArray() && !refs) node.forEach(child -> bindings(child,available,types,sources,false));
    }
    private static IllegalArgumentException bad(String message) { return new IllegalArgumentException(message); }
}
