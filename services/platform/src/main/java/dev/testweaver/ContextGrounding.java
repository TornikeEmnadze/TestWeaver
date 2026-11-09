package dev.testweaver;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

final class ContextGrounding {
    private ContextGrounding() {}
    static void validate(JsonNode scenario, JsonNode context) {
        Set<String> operations=new HashSet<>(), mappings=new HashSet<>(), completed=new HashSet<>();
        Map<String,Set<String>> dependencies=new HashMap<>();
        for (JsonNode bundle : context) {
            operations.add(bundle.path("operationId").asText());
            for (String query : List.of("prerequisites","producers","rules","db-checks")) for (JsonNode path : bundle.path(query)) {
                for (JsonNode node : path.path("nodes")) if (node.path("kind").asText().equals("DbCheck")) mappings.add(node.path("id").asText());
                for (JsonNode edge : path.path("edges")) if (edge.path("type").asText().equals("REQUIRES"))
                    dependencies.computeIfAbsent(edge.path("from").asText(),key->new HashSet<>()).add(edge.path("to").asText());
            }
        }
        for (JsonNode step : scenario.path("steps")) {
            if (step.has("operationId")) {
                String operation=step.path("operationId").asText();
                if (!operations.contains(operation)) throw new IllegalArgumentException("Operation is outside retrieved Neo4j context: "+operation);
                if (!completed.containsAll(dependencies.getOrDefault(operation,Set.of())))
                    throw new IllegalArgumentException("Missing earlier prerequisite operation for "+operation);
                completed.add(operation);
            } else if (!mappings.contains(step.path("check").path("queryId").asText()))
                throw new IllegalArgumentException("DB check is outside retrieved Neo4j context: "+step.path("check").path("queryId").asText());
        }
    }
}
