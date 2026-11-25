package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
class GraphReviewBuilder {
    record Source(String id, String hash, String body) {}
    private final ObjectMapper json;
    private static final Set<String> EXTRA_KINDS = Set.of("BusinessRule", "Value", "DbCheck", "ExternalService");
    private static final Map<String,String> PAIRS = Map.of("REQUIRES", "Operation:Operation", "PRODUCES", "Operation:Value",
            "CONSUMES", "Operation:Value", "APPLIES_TO", "BusinessRule:Operation", "VERIFIED_BY", "BusinessRule:DbCheck", "CALLS", "Operation:ExternalService");
    GraphReviewBuilder(ObjectMapper json) { this.json = json; }

    ObjectNode build(String project, String snapshot, JsonNode parsed, JsonNode input, Map<String,Source> sources) throws Exception {
        return build(project,snapshot,parsed,input,sources,false);
    }
    ObjectNode build(String project, String snapshot, JsonNode parsed, JsonNode input, Map<String,Source> sources, boolean candidateOnly) throws Exception {
        if (!input.path("nodes").isArray() || input.path("nodes").size() > 100 || !input.path("edges").isArray() || input.path("edges").size() > 200)
            throw bad("Review needs nodes and edges arrays, limited to 100 new nodes and 200 relationships.");
        if (!input.path("conflicts").isArray() || !input.path("conflicts").isEmpty()) throw bad("Resolve all listed evidence conflicts before approval.");
        var detected = EvidenceConflicts.detect(input);
        if (!candidateOnly && !detected.isEmpty()) throw bad(String.join("; ",detected));
        ObjectNode result = json.createObjectNode().put("projectId", project).put("snapshotId", snapshot).put("mode", "DOCUMENT_REVIEW");
        ArrayNode nodes = result.putArray("nodes"), edges = result.putArray("edges");
        Map<String,String> kinds = new HashMap<>();
        Set<String> edgeIds = new HashSet<>(), relationships = new HashSet<>();
        for (JsonNode original : parsed.path("nodes")) {
            ObjectNode node = original.deepCopy();
            approve(node, snapshot);
            nodes.add(node); kinds.put(node.path("id").asText(), node.path("kind").asText());
        }
        for (JsonNode original : parsed.path("edges")) {
            ObjectNode edge = original.deepCopy(); approve(edge, snapshot); edges.add(edge); edgeIds.add(edge.path("id").asText());
        }
        Set<String> mappings = new HashSet<>();
        if (sources.values().stream().anyMatch(source -> source.body().equals(libraryRules())))
            json.readTree(SeedSnapshot.resource("library/db-checks.json")).path("queries").fieldNames().forEachRemaining(mappings::add);
        for (JsonNode candidate : input.path("nodes")) {
            fields(candidate, Set.of("id","kind","statement","documentId","lineStart","lineEnd","claim"));
            String id = id(candidate, "id"), kind = candidate.path("kind").asText();
            if (!EXTRA_KINDS.contains(kind) || kinds.putIfAbsent(id, kind) != null) throw bad("Invalid kind or duplicate fact ID: " + id);
            if (kind.equals("DbCheck") && !mappings.contains(id)) throw bad("Unknown approved DB mapping: " + id);
            ObjectNode node = evidence(candidate, sources, project, snapshot).put("kind", kind);
            if (candidate.has("claim")) node.put("normalizedClaim",candidate.path("claim").toString());
            nodes.add(node);
            ObjectNode derived = node.deepCopy(); derived.remove("kind");
            derived.put("id", "derived-" + id).put("from", id).put("to", node.path("documentId").asText()).put("type", "DERIVED_FROM");
            if (!edgeIds.add(derived.path("id").asText())) throw bad("Conflicting source relationship ID.");
            edges.add(derived);
        }
        Map<String,List<String>> dependencies = new HashMap<>();
        for (JsonNode candidate : input.path("edges")) {
            fields(candidate, Set.of("id","type","from","to","statement","documentId","lineStart","lineEnd"));
            String id = id(candidate,"id"), from = id(candidate,"from"), to = id(candidate,"to"), type = candidate.path("type").asText();
            if (!edgeIds.add(id) || !relationships.add(from + ":" + type + ":" + to)) throw bad("Duplicate relationship: " + id);
            if (!PAIRS.containsKey(type) || !PAIRS.get(type).equals(kinds.get(from) + ":" + kinds.get(to))) throw bad("Invalid or unresolved relationship endpoints: " + id);
            edges.add(evidence(candidate, sources, project, snapshot).put("type", type).put("from",from).put("to",to));
            if (type.equals("REQUIRES")) dependencies.computeIfAbsent(from, key -> new ArrayList<>()).add(to);
        }
        for (String operation : dependencies.keySet()) visit(operation, dependencies, new HashSet<>(), 0);
        return result;
    }

    private static String libraryRules() {
        try { return SeedSnapshot.resource("library/business-rules.md"); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static void visit(String node, Map<String,List<String>> graph, Set<String> path, int depth) {
        if (!path.add(node)) throw bad("Dependency cycle at " + node);
        if (depth > 7) throw bad("Dependency chain exceeds seven levels.");
        for (String next : graph.getOrDefault(node,List.of())) visit(next,graph,path,depth+1);
        path.remove(node);
    }

    private ObjectNode evidence(JsonNode input, Map<String,Source> sources, String project, String snapshot) {
        String id = id(input,"id"), document = input.path("documentId").asText();
        Source source = sources.get(document);
        if (source == null) throw bad("Source document is outside this snapshot: " + document);
        int first = input.path("lineStart").asInt(), last = input.path("lineEnd").asInt();
        String[] lines = source.body().split("\n",-1);
        if (!input.path("lineStart").isIntegralNumber() || !input.path("lineEnd").isIntegralNumber() || first < 1 || last < first || last > lines.length || last-first > 20)
            throw bad("Source range must refer to at most 21 existing lines.");
        String statement = input.path("statement").asText();
        if (!input.path("statement").isTextual() || statement.isBlank() || statement.length() > 2000) throw bad("Every fact needs a statement of 1–2000 characters.");
        String location = "L" + first + "-L" + last;
        String evidence=String.join("\n",Arrays.copyOfRange(lines,first-1,last));
        if (evidence.length()>8000) throw bad("Source excerpt exceeds 8000 characters; choose a smaller range.");
        ObjectNode fact = json.createObjectNode().put("id",id).put("projectId",project).put("snapshotId",snapshot)
                .put("reviewStatus","APPROVED").put("origin","HUMAN_REVIEW").put("statement",statement)
                .put("documentId",document).put("sourceSha256",source.hash()).put("sourceLocation",location)
                .put("evidence",evidence);
        fact.putArray("sourceRefs").add(document + ":" + location + "@" + source.hash());
        return fact;
    }

    private static void approve(ObjectNode node, String snapshot) { node.put("snapshotId",snapshot).put("reviewStatus","APPROVED").put("origin","HUMAN_REVIEW"); }
    private static String id(JsonNode node, String field) {
        String value = node.path(field).asText();
        if (!value.matches("[A-Za-z][A-Za-z0-9_.-]{0,99}")) throw bad("Invalid " + field + "; use 1–100 letters, numbers, dots, underscores or hyphens.");
        return value;
    }
    private static void fields(JsonNode node, Set<String> allowed) {
        if (!node.isObject()) throw bad("Each fact must be an object.");
        node.fieldNames().forEachRemaining(key -> { if (!allowed.contains(key)) throw bad("Unexpected review field: " + key); });
    }
    private static IllegalArgumentException bad(String message) { return new IllegalArgumentException(message); }
}
