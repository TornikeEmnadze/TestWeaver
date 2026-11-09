package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.core.io.ClassPathResource;

record SeedSnapshot(String projectId, String snapshotId, String documentId, String document,
                    String documentHash, String json, String hash, List<Map<String,Object>> nodes,
                    List<Map<String,Object>> edges) {
    static final Set<String> KINDS = Set.of("Operation", "Value", "BusinessRule", "DbCheck", "SourceDocumentVersion", "ExternalService");
    static final Set<String> EDGES = Set.of("REQUIRES", "PRODUCES", "CONSUMES", "APPLIES_TO", "VERIFIED_BY", "DERIVED_FROM", "CALLS");

    static String resource(String path) throws IOException {
        try (var in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    static SeedSnapshot load(ObjectMapper mapper) throws Exception {
        return load(mapper, "seed/snapshot.json", "seed/foundation.md");
    }

    static SeedSnapshot load(ObjectMapper mapper, String snapshotPath, String sourcePath) throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(resource(snapshotPath));
        String doc = resource(sourcePath);
        String docHash = sha256(doc);
        String project = root.required("projectId").asText();
        String snapshot = root.required("snapshotId").asText();
        String documentId = root.required("documentId").asText();
        List<Map<String,Object>> nodes = new ArrayList<>();
        List<Map<String,Object>> edges = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode node : root.required("nodes")) {
            String id = node.required("id").asText(), kind = node.required("kind").asText();
            if (!KINDS.contains(kind) || !ids.add(id)) throw new IllegalArgumentException("Invalid/duplicate seed node");
            var props = properties(node, project, snapshot, documentId, docHash, doc);
            props.put("kind", kind);
            nodes.add(props);
        }
        Set<String> edgeIds = new HashSet<>();
        for (JsonNode edge : root.required("edges")) {
            String type = edge.required("type").asText();
            String from = edge.required("from").asText(), to = edge.required("to").asText();
            if (!EDGES.contains(type) || !ids.contains(from) || !ids.contains(to)
                    || !edgeIds.add(edge.required("id").asText())) throw new IllegalArgumentException("Invalid seed edge");
            var props = properties(edge, project, snapshot, documentId, docHash, doc);
            props.put("type", type); props.put("from", from); props.put("to", to);
            edges.add(props);
        }
        // Canonical facts include the source hash and full evidence properties, not just the input template.
        root.put("documentSha256", docHash);
        root.set("nodes", mapper.valueToTree(nodes)); root.set("edges", mapper.valueToTree(edges));
        String json = mapper.writeValueAsString(root);
        return new SeedSnapshot(project, snapshot, documentId, doc, docHash, json, sha256(json), nodes, edges);
    }

    private static Map<String,Object> properties(JsonNode input, String project, String snapshot,
                                                  String document, String hash, String body) {
        int line = input.required("line").asInt();
        String[] lines = body.split("\n");
        if (line < 1 || line > lines.length) throw new IllegalArgumentException("Invalid source line");
        var props = new LinkedHashMap<String,Object>();
        props.put("id", input.required("id").asText());
        props.put("projectId", project); props.put("snapshotId", snapshot);
        props.put("reviewStatus", "APPROVED"); props.put("origin", "FIXTURE");
        props.put("sourceRefs", List.of(document + ":L" + line + "-L" + line + "@" + hash));
        props.put("statement", lines[line - 1]);
        return props;
    }

    static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
