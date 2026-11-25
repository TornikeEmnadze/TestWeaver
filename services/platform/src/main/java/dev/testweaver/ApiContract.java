package dev.testweaver;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.util.*;

/** Contract metadata retained as a JSON string on the reviewed Neo4j operation. */
final class ApiContract {
    private ApiContract() {}

    static JsonNode read(String text) throws Exception {
        ObjectMapper mapper = text.stripLeading().startsWith("{") ? new ObjectMapper() : new ObjectMapper(new YAMLFactory());
        try (var parser = mapper.createParser(text)) {
            parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            JsonNode root = mapper.readTree(parser);
            if (parser.nextToken() != null) throw bad("A contract must contain one document.");
            return root;
        }
    }

    static ObjectNode operation(ObjectMapper json, JsonNode root, JsonNode path, JsonNode operation) {
        ObjectNode result = json.createObjectNode();
        int[] remaining = {150_000};
        Map<String, JsonNode> parameters = new LinkedHashMap<>();
        for (JsonNode container : List.of(path, operation)) for (JsonNode raw : container.path("parameters")) {
            JsonNode parameter = resolve(root, raw, new HashSet<>(), 0, remaining);
            parameters.put(parameter.path("in").asText() + ":" + parameter.path("name").asText(), parameter);
        }
        ArrayNode list = result.putArray("parameters");
        for (JsonNode parameter : parameters.values()) {
            if (parameter.path("in").asText().equals("body")) {
                ObjectNode body = result.putObject("requestBody");
                body.put("required", parameter.path("required").asBoolean());
                body.putObject("content").putObject("application/json").set("schema", parameter.path("schema"));
            } else list.add(parameter);
        }
        if (operation.has("requestBody")) result.set("requestBody", resolve(root, operation.get("requestBody"), new HashSet<>(), 0, remaining));
        result.set("responses", resolve(root, operation.path("responses"), new HashSet<>(), 0, remaining));
        result.set("security", operation.has("security") ? operation.get("security") : root.path("security"));
        result.set("securitySchemes", root.has("swagger") ? root.path("securityDefinitions") : root.path("components").path("securitySchemes"));
        result.set("servers", operation.has("servers") ? operation.get("servers") : path.has("servers") ? path.get("servers") : root.path("servers"));
        result.put("basePath", root.path("basePath").asText(""));
        result.put("summary", operation.path("summary").asText(""));
        result.put("description", operation.path("description").asText(""));
        return result;
    }

    private static JsonNode resolve(JsonNode root, JsonNode node, Set<String> trail, int depth, int[] remaining) {
        remaining[0] -= node.isTextual() ? 1 + node.textValue().length() : 1;
        if (remaining[0] < 0) throw bad("Expanded operation exceeds the contract metadata budget.");
        if (depth > 48) throw bad("Contract reference expansion exceeds 48 levels.");
        if (node.isObject()) {
            ObjectNode result = JsonNodeFactory.instance.objectNode();
            Set<String> next = new HashSet<>(trail);
            if (node.has("$ref")) {
                String ref = node.path("$ref").asText();
                if (!ref.startsWith("#/") || root.at(ref.substring(1)).isMissingNode()) throw bad("Unresolved local contract reference.");
                if (!next.add(ref)) return node;
                JsonNode resolved = resolve(root, root.at(ref.substring(1)), next, depth + 1, remaining);
                if (!resolved.isObject()) throw bad("Contract reference must point to an object.");
                result.setAll((ObjectNode) resolved);
            }
            node.fields().forEachRemaining(e -> {
                if (!e.getKey().equals("$ref")) result.set(e.getKey(), resolve(root, e.getValue(), next, depth + 1, remaining));
            });
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = JsonNodeFactory.instance.arrayNode();
            node.forEach(child -> result.add(resolve(root, child, trail, depth + 1, remaining)));
            return result;
        }
        return node;
    }

    static boolean uploaded(JsonNode scenario) {
        return scenario.path("environmentRef").asText().equals("uploaded-api");
    }

    static Map<String, JsonNode> operations(JsonNode context) {
        Map<String, JsonNode> result = new LinkedHashMap<>();
        for (JsonNode bundle : context) {
            JsonNode operation = bundle.path("operation");
            if (!operation.path("contractJson").isTextual()) throw bad("Reimport this API contract to include request and response schemas.");
            result.put(operation.path("id").asText(), operation);
        }
        return result;
    }

    static ObjectNode mappings(ObjectMapper json, JsonNode context) throws Exception {
        ObjectNode result = json.createObjectNode();
        for (JsonNode bundle : context) for (JsonNode path : bundle.path("db-checks")) for (JsonNode node : path.path("nodes"))
            if (node.path("kind").asText().equals("DbCheck") && node.has("mappingJson"))
                result.set(node.path("id").asText(), json.readTree(node.path("mappingJson").asText()));
        return result;
    }

    static void mapping(JsonNode mapping) {
        String sql = mapping.path("sql").asText().strip();
        if (sql.length() > 10000) throw bad("DB query exceeds 10 KB.");
        if (!sql.toUpperCase(Locale.ROOT).startsWith("SELECT ") || sql.contains(";") || sql.contains("--") || sql.contains("/*"))
            throw bad("DB mappings require a single SELECT statement without comments.");
        if (!mapping.path("parameters").isArray() || mapping.path("parameters").size() > 30)
            throw bad("Each DB mapping needs an ordered parameters array.");
        Set<String> names = new HashSet<>();
        for (JsonNode name : mapping.path("parameters"))
            if (!name.isTextual() || !name.asText().matches("[A-Za-z][A-Za-z0-9_-]{0,127}") || !names.add(name.asText()))
                throw bad("DB parameter names must be unique identifiers.");
    }

    static void validate(JsonNode scenario, JsonNode context, ObjectMapper json) throws Exception {
        Map<String, JsonNode> operations = operations(context);
        ObjectNode mappings = mappings(json, context);
        for (JsonNode step : scenario.path("steps")) {
            if (!step.path("type").asText().equals("http")) {
                JsonNode mapping = mappings.path(step.path("check").path("queryId").asText());
                mapping(mapping);
                Set<String> names = new HashSet<>();
                mapping.path("parameters").forEach(n -> names.add(n.asText()));
                Set<String> supplied = new HashSet<>();
                step.path("check").path("parameters").fieldNames().forEachRemaining(supplied::add);
                if (!names.equals(supplied)) throw bad("DB parameters differ from the reviewed mapping.");
                continue;
            }
            JsonNode operation = operations.get(step.path("operationId").asText());
            if (operation == null) throw bad("Operation is outside retrieved contract.");
            JsonNode contract = json.readTree(operation.path("contractJson").asText());
            String status = step.path("expectedStatus").asText();
            if (!contract.path("responses").has(status) && !contract.path("responses").has(status.charAt(0) + "XX") && !contract.path("responses").has("default"))
                throw bad("Expected HTTP status is absent from the contract: " + status);
            Set<String> allowed = new HashSet<>();
            for (JsonNode parameter : contract.path("parameters")) {
                String name = parameter.path("in").asText() + "." + parameter.path("name").asText();
                if (!Set.of("path", "query", "header", "cookie").contains(parameter.path("in").asText()))
                    throw bad("Unsupported parameter location: " + parameter.path("in").asText());
                allowed.add(name);
                if ((parameter.path("required").asBoolean() || parameter.path("in").asText().equals("path")) && !step.path("parameters").has(name))
                    throw bad("Missing contract parameter: " + name);
            }
            step.path("parameters").fieldNames().forEachRemaining(name -> {
                if (!allowed.contains(name)) throw bad("Unknown contract parameter: " + name);
            });
            if (!contract.has("requestBody") && !step.path("body").isEmpty()) throw bad("Body supplied for an operation without a request body.");
            if (contract.has("requestBody") && !contract.path("requestBody").path("content").has("application/json"))
                throw bad("This generator currently requires application/json request bodies.");
        }
    }

    private static IllegalArgumentException bad(String message) { return new IllegalArgumentException(message); }
}
