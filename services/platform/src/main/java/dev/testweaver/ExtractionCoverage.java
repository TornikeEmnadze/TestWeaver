package dev.testweaver;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.regex.Pattern;

/** Review prompts about omissions that can be checked against the imported contract and cited text. */
final class ExtractionCoverage {
    private ExtractionCoverage() {}

    static List<String> notes(JsonNode graph, ObjectMapper json) throws Exception {
        Set<String> notes = new LinkedHashSet<>();
        Map<String, JsonNode> nodes = new HashMap<>();
        for (JsonNode node : graph.path("nodes")) nodes.put(node.path("id").asText(), node);
        Map<String, List<String>> rules = new HashMap<>(), consumed = new HashMap<>(), prerequisites = new HashMap<>(), producers = new HashMap<>();
        for (JsonNode edge : graph.path("edges")) {
            String from = edge.path("from").asText(), to = edge.path("to").asText();
            switch (edge.path("type").asText()) {
                case "APPLIES_TO" -> rules.computeIfAbsent(to, k -> new ArrayList<>()).add(from);
                case "CONSUMES" -> consumed.computeIfAbsent(from, k -> new ArrayList<>()).add(to);
                case "REQUIRES" -> prerequisites.computeIfAbsent(from, k -> new ArrayList<>()).add(to);
                case "PRODUCES" -> producers.computeIfAbsent(to, k -> new ArrayList<>()).add(from);
            }
        }
        for (JsonNode op : graph.path("nodes")) {
            if (!op.path("kind").asText().equals("Operation")) continue;
            String id = op.path("id").asText();
            List<String> applicable = rules.getOrDefault(id, List.of());
            if (applicable.isEmpty()) notes.add(id + " has no linked business rule. Check the uploaded requirements for this operation.");
            if (!op.hasNonNull("contractJson")) continue;
            JsonNode contract = json.readTree(op.get("contractJson").asText());
            for (JsonNode parameter : contract.path("parameters")) {
                if (!parameter.path("in").asText().equals("path")) continue;
                boolean linked = consumed.getOrDefault(id, List.of()).stream().anyMatch(value ->
                        !Collections.disjoint(producers.getOrDefault(value, List.of()), prerequisites.getOrDefault(id, List.of())));
                if (!linked) {
                    notes.add(id + " takes a path parameter but has no complete producer, consumer and prerequisite chain. Check whether its input comes from an earlier operation.");
                    break;
                }
            }
            Set<String> literals = new LinkedHashSet<>();
            for (JsonNode values : contract.path("responses").findValues("enum"))
                for (JsonNode value : values) if (value.isTextual() && !value.asText().isBlank()) literals.add(value.asText());
            for (String ruleId : applicable) {
                JsonNode rule = nodes.get(ruleId);
                // A compound source line can support separate HTTP and stored-state rules.
                StringBuilder statements = new StringBuilder();
                for (String siblingId : applicable) {
                    JsonNode sibling = nodes.get(siblingId);
                    if (sibling.path("documentId").equals(rule.path("documentId")) && sibling.path("sourceLocation").equals(rule.path("sourceLocation")))
                        statements.append(sibling.path("statement").asText()).append(' ').append(sibling.path("normalizedClaim").asText()).append(' ');
                }
                String evidence = rule.path("evidence").asText().strip();
                String statement = rule.path("statement").asText().strip();
                if (statement.endsWith(".") && evidence.startsWith(statement + " ")) {
                    String rest = evidence.substring(statement.length()).strip();
                    if (statements.indexOf(rest) < 0)
                        notes.add(ruleId + " quotes the start of its source. Check the remaining text: " + rest.substring(0, Math.min(rest.length(), 300)));
                }
                for (String literal : literals) {
                    Pattern token = Pattern.compile("(?<![\\w-])" + Pattern.quote(literal) + "(?![\\w-])");
                    if (token.matcher(rule.path("evidence").asText()).find() && !token.matcher(statements).find())
                        notes.add(ruleId + " cites " + rule.path("sourceLocation").asText() + ". The source mentions " + literal + ", which is missing from rules for this operation at that citation. Check the expected state.");
                }
            }
        }
        return List.copyOf(notes);
    }
}
