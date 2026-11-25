package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
class DocumentParser {
    record Document(String name, String kind, String body) {}
    record Source(String id, String name, String kind, String body, String sha256) {}
    record Parsed(SeedSnapshot snapshot, List<Source> documents, List<String> warnings) {}
    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete", "head", "options", "trace");
    private final ObjectMapper json;

    DocumentParser(ObjectMapper json) { this.json = json; }

    Parsed parse(String project, List<Document> input) throws Exception {
        if (project == null || !project.matches("[a-z][a-z0-9-]{2,39}") || Set.of("library", "foundation").contains(project))
            throw new IllegalArgumentException("Use a project ID of 3–40 lowercase letters, numbers or hyphens; library and foundation are reserved.");
        if (input == null || input.isEmpty() || input.size() > 5) throw new IllegalArgumentException("Choose between one and five documents.");
        String snapshot = "import-" + UUID.randomUUID();
        var sources = new ArrayList<Source>();
        var nodes = new ArrayList<Map<String,Object>>();
        var edges = new ArrayList<Map<String,Object>>();
        var warnings = new ArrayList<String>();
        var names = new HashSet<String>();
        var operationIds = new HashSet<String>();
        int total = 0;
        for (Document document : input) {
            if (document == null || document.name() == null || !document.name().matches("[A-Za-z0-9][A-Za-z0-9._ -]{0,99}")
                    || !names.add(document.name().toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("Document names must be unique simple filenames, up to 100 characters.");
            if (!Set.of("OPENAPI", "MARKDOWN", "TEXT", "DB_MAPPINGS").contains(Objects.requireNonNullElse(document.kind(), "")))
                throw new IllegalArgumentException("Supported document kinds are OPENAPI, MARKDOWN, TEXT and DB_MAPPINGS.");
            if (document.body() == null || document.body().isBlank() || document.body().indexOf('\0') >= 0)
                throw new IllegalArgumentException("Documents must contain nonempty text without null characters.");
            String body = document.body().replace("\r\n", "\n").replace('\r', '\n');
            int size = body.getBytes(StandardCharsets.UTF_8).length;
            total += size;
            if (size > 1_000_000 || total > 2_000_000) throw new IllegalArgumentException("Limit each document to 1 MB and the whole import to 2 MB.");
            String hash = SeedSnapshot.sha256(body);
            String id = "doc-" + SeedSnapshot.sha256(document.kind() + "\n" + document.name() + "\n" + hash);
            var source = new Source(id, document.name(), document.kind(), body, hash);
            sources.add(source);
            var sourceNode = fact(project, snapshot, id, source, "L1-L" + body.split("\n", -1).length);
            sourceNode.put("kind", "SourceDocumentVersion");
            sourceNode.put("name", document.name());
            sourceNode.put("documentKind", document.kind());
            nodes.add(sourceNode);
            if (document.kind().equals("OPENAPI")) {
                JsonNode root = ApiContract.read(body);
                if (root == null || !root.isObject() || (!root.path("openapi").asText().matches("3\\.[01]\\.\\d+") && !root.path("swagger").asText().equals("2.0")))
                    throw new IllegalArgumentException("Use OpenAPI 3.0/3.1 or Swagger 2.0 in JSON or YAML.");
                if (!root.path("info").path("title").isTextual() || !root.path("info").path("version").isTextual() || !root.path("paths").isObject())
                    throw new IllegalArgumentException("OpenAPI requires info.title, info.version and a paths object.");
                validateReferences(root, root, 0);
                var paths = root.path("paths").fields();
                while (paths.hasNext()) {
                    var path = paths.next();
                    if (!path.getKey().startsWith("/") || path.getKey().length() > 500 || !path.getValue().isObject() || path.getValue().has("$ref"))
                        throw new IllegalArgumentException("Paths must be inline objects with paths beginning with / (maximum 500 characters).");
                    var methods = path.getValue().fields();
                    while (methods.hasNext()) {
                        var method = methods.next();
                        if (!METHODS.contains(method.getKey())) continue;
                        JsonNode operation = method.getValue();
                        String op = operation.path("operationId").asText();
                        if (op.isBlank()) op = method.getKey() + "-" + SeedSnapshot.sha256(path.getKey()).substring(0, 16);
                        if (!operation.isObject() || !op.matches("[A-Za-z][A-Za-z0-9_.-]{0,99}") || !operationIds.add(op))
                            throw new IllegalArgumentException("Each operation needs a unique operationId (1–100 letters, numbers, dots, underscores or hyphens).");
                        if (!operation.path("responses").isObject() || operation.path("responses").isEmpty())
                            throw new IllegalArgumentException("Each operation needs a nonempty responses object.");
                        if (operationIds.size() > 200) throw new IllegalArgumentException("Limit each snapshot to 200 operations.");
                        var node = fact(project, snapshot, op, source, "#/paths/" + pointer(path.getKey()) + "/" + method.getKey());
                        node.put("kind", "Operation"); node.put("method", method.getKey().toUpperCase(Locale.ROOT));
                        node.put("path", root.path("basePath").asText("") + path.getKey());
                        node.put("contractJson", json.writeValueAsString(ApiContract.operation(json, root, path.getValue(), operation)));
                        node.put("statement", method.getKey().toUpperCase(Locale.ROOT) + " " + path.getKey());
                        nodes.add(node);
                        var edge = new LinkedHashMap<>(node);
                        edge.remove("kind"); edge.remove("method"); edge.remove("path"); edge.remove("contractJson");
                        edge.put("id", "source-" + op); edge.put("from", op); edge.put("to", id); edge.put("type", "DERIVED_FROM");
                        edges.add(edge);
                    }
                }
                warnings.add(document.name() + ": endpoint contracts parsed; review source requirements and dependencies before planning.");
            } else if (document.kind().equals("DB_MAPPINGS")) {
                JsonNode queries = json.readTree(body).path("queries");
                if (!queries.isObject() || queries.isEmpty() || queries.size() > 50) throw new IllegalArgumentException("DB mappings require a queries object with 1–50 named queries.");
                var entries = queries.fields();
                while (entries.hasNext()) {
                    var entry = entries.next();
                    if (!entry.getKey().matches("[A-Za-z][A-Za-z0-9_.-]{0,99}")) throw new IllegalArgumentException("Invalid DB check ID.");
                    ApiContract.mapping(entry.getValue());
                    var node = fact(project, snapshot, entry.getKey(), source, "#/queries/" + pointer(entry.getKey()));
                    node.put("kind", "DbCheck");
                    node.put("mappingJson", json.writeValueAsString(entry.getValue()));
                    node.put("statement", entry.getValue().path("description").asText(entry.getKey()));
                    nodes.add(node);
                }
            } else {
                warnings.add(document.name() + ": source text saved; add or load candidate business rules and dependencies, then review their evidence before approving context.");
            }
        }
        Set<String> factIds = new HashSet<>();
        for (var node : nodes) if (!factIds.add((String)node.get("id"))) throw new IllegalArgumentException("Operation, document and DB check IDs must be unique within an import.");
        warnings.add("Imported facts are UNREVIEWED. They are excluded from approved dependency and requirement retrieval. No AI provider was called.");
        String canonical = json.writeValueAsString(Map.of("projectId", project, "snapshotId", snapshot, "mode", "DOCUMENT_IMPORT",
                "nodes", nodes, "edges", edges, "warnings", warnings));
        return new Parsed(new SeedSnapshot(project, snapshot, "", "", "", canonical, SeedSnapshot.sha256(canonical), nodes, edges), sources, warnings);
    }

    private static Map<String,Object> fact(String project, String snapshot, String id, Source source, String location) {
        var fact = new LinkedHashMap<String,Object>();
        fact.put("id", id); fact.put("projectId", project); fact.put("snapshotId", snapshot);
        fact.put("reviewStatus", "UNREVIEWED"); fact.put("origin", "DOCUMENT_IMPORT");
        fact.put("documentId", source.id()); fact.put("sourceSha256", source.sha256()); fact.put("sourceLocation", location);
        fact.put("sourceRefs", List.of(source.id() + ":" + location + "@" + source.sha256()));
        return fact;
    }

    private void validateReferences(JsonNode node, JsonNode root, int depth) {
        if (depth > 64) throw new IllegalArgumentException("JSON nesting exceeds 64 levels.");
        if (node.isObject() && node.has("$ref")) {
            String ref = node.path("$ref").asText();
            if (!ref.startsWith("#/") || ref.contains("%")) throw new IllegalArgumentException("Only local JSON-pointer $ref values are supported; remote files are never fetched.");
            try {
                if (root.at(ref.substring(1)).isMissingNode()) throw new IllegalArgumentException("Unresolved OpenAPI reference: " + ref);
            } catch (IllegalArgumentException e) { throw new IllegalArgumentException("Invalid or unresolved local OpenAPI reference."); }
        }
        if (node.isContainerNode()) node.forEach(child -> validateReferences(child, root, depth + 1));
    }

    private static String pointer(String value) { return value.replace("~", "~0").replace("/", "~1"); }
}
