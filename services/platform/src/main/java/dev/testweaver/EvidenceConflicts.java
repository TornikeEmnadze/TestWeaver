package dev.testweaver;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

/** Checks normalized claims; prose interpretation remains subject to review. */
final class EvidenceConflicts {
    private EvidenceConflicts() {}

    static List<String> detect(JsonNode input) {
        List<String> conflicts = new ArrayList<>();
        Map<List<String>,JsonNode> claims = new HashMap<>();
        for (JsonNode node : input.path("nodes")) {
            if (!node.has("claim")) continue;
            JsonNode claim = node.path("claim");
            if (!node.path("kind").asText().equals("BusinessRule") || !claim.isObject() || claim.size()!=4)
                throw new IllegalArgumentException("Only business rules may have a claim with subject, predicate, condition and value.");
            for (String field : List.of("subject","predicate","condition","value"))
                if (!claim.path(field).isTextual() || claim.path(field).asText().isBlank() || claim.path(field).asText().length()>200)
                    throw new IllegalArgumentException("Claim fields must be strings of 1–200 characters.");
            List<String> key = List.of(normalize(claim,"subject"),normalize(claim,"predicate"),normalize(claim,"condition"));
            JsonNode prior = claims.putIfAbsent(key,node);
            if (prior!=null && !normalize(prior.path("claim"),"value").equals(normalize(claim,"value")))
                conflicts.add("Contradictory claims: " + prior.path("id").asText() + " and " + node.path("id").asText()
                        + " disagree on " + String.join(" / ",key));
        }
        Map<String,String> producers = new HashMap<>();
        for (JsonNode edge : input.path("edges")) {
            if (!edge.path("type").asText().equals("PRODUCES")) continue;
            String value=edge.path("to").asText(), producer=edge.path("from").asText();
            String prior=producers.putIfAbsent(value,producer);
            if (prior!=null && !prior.equals(producer)) conflicts.add("Ambiguous producer for " + value + ": " + prior + " and " + producer
                    + ". Use separate value IDs for distinct outputs.");
        }
        return List.copyOf(conflicts);
    }

    private static String normalize(JsonNode node,String field) { return node.path(field).asText().trim().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT); }
}
