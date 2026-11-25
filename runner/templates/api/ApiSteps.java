package dev.testweaver.generated.steps;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import dev.testweaver.generated.reporting.ExecutionReport;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.regex.*;
import static dev.testweaver.generated.data.SuiteConstants.*;

/** Executes the reviewed steps against the operator's configured API and database. */
public abstract class ApiSteps {
    private final ObjectMapper json = new ObjectMapper();
    private final JsonNode scenario = read(SCENARIO_RESOURCE);
    private final JsonNode contracts = read(CONTRACT_RESOURCE);
    private final JsonNode mappings = read(MAPPING_RESOURCE);
    private final Map<String, JsonNode> variables = new HashMap<>();
    private final ExecutionReport report = new ExecutionReport(UUID.randomUUID().toString());

    protected ApiSteps() {
        List<String> ids = new ArrayList<>();
        scenario.path("steps").forEach(step -> ids.add(step.path("id").asText()));
        report.scenario(scenario.path("id").asText(), scenario.path("version").asInt(), ids);
        for (JsonNode variable : scenario.path("variables"))
            if (variable.has("initial")) variables.put(variable.path("name").asText(), value(variable.get("initial")));
    }

    protected void execute(int index) throws Exception {
        JsonNode step = scenario.path("steps").get(index);
        List<String> sources = new ArrayList<>();
        step.path("sourceRefs").forEach(ref -> sources.add(ref.asText()));
        report.step(step.path("id").asText(), step.path("type").asText(), sources, () -> {
            switch (step.path("type").asText()) {
                case "http" -> http(step);
                case "db-check" -> database(step.path("check"));
                case "poll" -> {
                    long deadline = System.nanoTime() + step.path("timeoutMs").asLong() * 1_000_000;
                    for (int attempt = 1; ; attempt++) {
                        report.attempt(attempt);
                        try { database(step.path("check")); break; }
                        catch (AssertionError failure) {
                            long remaining = (deadline - System.nanoTime()) / 1_000_000;
                            if (attempt >= step.path("maxAttempts").asInt() || remaining <= 0) throw failure;
                            Thread.sleep(Math.min(remaining, step.path("intervalMs").asLong()));
                        }
                    }
                }
                default -> throw new IllegalArgumentException("Unsupported step type");
            }
            return null;
        });
    }

    private void http(JsonNode step) throws Exception {
        JsonNode operation = contracts.path(step.path("operationId").asText());
        JsonNode contract = operation.path("contract");
        String baseUrl = required("TEST_BASE_URL");
        var request = RestAssured.given().baseUri(baseUrl).redirects().follow(false)
                .config(RestAssured.config().httpClient(RestAssured.config().getHttpClientConfig()
                        .setParam("http.connection.timeout", 10000).setParam("http.socket.timeout", 10000)));
        JsonNode headers = json.readTree(System.getenv().getOrDefault("TEST_HEADERS", "{}"));
        if (!headers.isObject()) throw new IllegalArgumentException("TEST_HEADERS must be a JSON object");
        headers.fields().forEachRemaining(entry -> request.header(entry.getKey(), entry.getValue().asText()));
        String bearer = System.getenv("TEST_BEARER_TOKEN");
        if (bearer != null && !bearer.isBlank()) request.header("Authorization", "Bearer " + bearer);
        var parameters = step.path("parameters").fields();
        while (parameters.hasNext()) {
            var entry = parameters.next();
            String[] key = entry.getKey().split("\\.", 2);
            Object parameter = json.convertValue(value(entry.getValue()), Object.class);
            switch (key[0]) {
                case "path" -> request.pathParam(key[1], parameter);
                case "query" -> {
                    JsonNode definition = null;
                    for (JsonNode item : contract.path("parameters"))
                        if (item.path("in").asText().equals("query") && item.path("name").asText().equals(key[1])) definition = item;
                    if (parameter instanceof List<?> values && definition != null && definition.has("explode") && !definition.path("explode").asBoolean())
                        request.queryParam(key[1], String.join(",", values.stream().map(Object::toString).toList()));
                    else if (parameter instanceof List<?> values) request.queryParam(key[1], values);
                    else request.queryParam(key[1], parameter);
                }
                case "header" -> request.header(key[1], parameter);
                case "cookie" -> request.cookie(key[1], parameter);
                default -> throw new IllegalArgumentException("Unsupported parameter location");
            }
        }
        JsonNode body = value(step.path("body"));
        if (contract.has("requestBody")) request.contentType("application/json").body(json.writeValueAsString(body));
        Response response = request.request(operation.path("method").asText(), operation.path("path").asText());
        JsonNode responseBody;
        try { responseBody = response.asByteArray().length == 0 ? NullNode.getInstance() : json.readTree(response.asString()); }
        catch (com.fasterxml.jackson.core.JsonProcessingException ignored) { responseBody = TextNode.valueOf(response.asString()); }
        report.http(step.path("operationId").asText(), body, step.path("expectedStatus").asInt(), response.statusCode(), json.writeValueAsString(responseBody));
        if (response.statusCode() != step.path("expectedStatus").asInt())
            throw new AssertionError("Expected HTTP " + step.path("expectedStatus").asInt() + ", received " + response.statusCode());
        if (step.path("extract").isEmpty() && step.path("assertions").isEmpty()) return;
        JsonNode result = responseBody;
        for (JsonNode extraction : step.path("extract")) {
            JsonNode extracted = at(result, extraction.path("path").asText());
            if (extracted.isMissingNode() || extracted.isNull()) throw new AssertionError("Missing extracted value " + extraction.path("path").asText());
            String type = extraction.path("valueType").asText();
            boolean valid = switch (type) {
                case "string" -> extracted.isTextual();
                case "integer" -> extracted.isIntegralNumber();
                case "decimal" -> extracted.isNumber();
                case "boolean" -> extracted.isBoolean();
                case "object" -> extracted.isObject();
                case "array" -> extracted.isArray();
                default -> false;
            };
            if (!valid) throw new AssertionError("Extracted value type differs for " + extraction.path("variable").asText());
            variables.put(extraction.path("variable").asText(), extracted);
        }
        for (JsonNode assertion : step.path("assertions")) check(assertion, result);
    }

    private void database(JsonNode check) throws Exception {
        JsonNode mapping = mappings.path(check.path("queryId").asText());
        try (Connection connection = DriverManager.getConnection(required("TEST_DB_URL"), required("TEST_DB_USER"), required("TEST_DB_PASSWORD"))) {
            connection.setAutoCommit(false);
            connection.setReadOnly(true);
            try (PreparedStatement statement = connection.prepareStatement(mapping.path("sql").asText())) {
                statement.setQueryTimeout(10);
                statement.setMaxRows(2);
                int position = 0;
                for (JsonNode name : mapping.path("parameters")) {
                    JsonNode argument = value(check.path("parameters").path(name.asText()));
                    statement.setObject(++position, json.convertValue(argument, Object.class));
                }
                try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next()) throw new AssertionError("DB check returned no row");
                    ObjectNode result = json.createObjectNode();
                    ResultSetMetaData metadata = rows.getMetaData();
                    for (int column = 1; column <= metadata.getColumnCount(); column++)
                        result.set(metadata.getColumnLabel(column), json.valueToTree(rows.getObject(column)));
                    if (rows.next()) throw new AssertionError("DB check returned multiple rows; use an aggregate or a unique predicate");
                    report.database(check.path("queryId").asText(), value(check.path("parameters")), result);
                    check(check.path("assertion"), result);
                }
            } finally { connection.rollback(); }
        }
    }

    private void check(JsonNode assertion, JsonNode body) {
        JsonNode actual = at(body, assertion.path("path").asText());
        switch (assertion.path("operator").asText()) {
            case "exists" -> {
                if (actual.isMissingNode() || actual.isNull()) throw new AssertionError("Expected value at " + assertion.path("path").asText());
            }
            case "absent" -> {
                if (!actual.isMissingNode()) throw new AssertionError("Expected absent field at " + assertion.path("path").asText());
            }
            case "equals" -> {
                JsonNode expected = value(assertion.path("expected"));
                report.assertion(assertion.path("path").asText(), expected, actual);
                boolean equal = expected.isNumber() && actual.isNumber()
                        ? expected.decimalValue().compareTo(actual.decimalValue()) == 0 : expected.equals(actual);
                if (!equal) throw new AssertionError("Value differs at " + assertion.path("path").asText());
            }
            default -> throw new IllegalArgumentException("Unknown assertion operator");
        }
    }

    private JsonNode value(JsonNode input) {
        if (input.has("literal") && input.has("valueType"))
            return input.path("valueType").asText().equals("decimal")
                    ? DecimalNode.valueOf(new BigDecimal(input.path("literal").asText())) : input.path("literal");
        if (input.has("fromVariable")) {
            JsonNode result = variables.get(input.path("fromVariable").asText());
            if (result == null) throw new IllegalArgumentException("Unbound variable " + input.path("fromVariable").asText());
            return result;
        }
        if (input.has("leftVariable")) {
            JsonNode left = variables.get(input.path("leftVariable").asText());
            if (left == null || !left.isIntegralNumber()) throw new IllegalArgumentException("Expected integer variable");
            long right = input.path("rightInteger").asLong();
            return LongNode.valueOf(input.path("operator").asText().equals("integer-add")
                    ? Math.addExact(left.asLong(), right) : Math.subtractExact(left.asLong(), right));
        }
        if (input.isObject()) {
            ObjectNode result = json.createObjectNode();
            input.fields().forEachRemaining(entry -> result.set(entry.getKey(), value(entry.getValue())));
            return result;
        }
        if (input.isArray()) {
            ArrayNode result = json.createArrayNode();
            input.forEach(item -> result.add(value(item)));
            return result;
        }
        throw new IllegalArgumentException("Request values must use typed bindings");
    }

    private JsonNode at(JsonNode node, String path) {
        Matcher tokens = Pattern.compile("\\.([A-Za-z_][A-Za-z0-9_]*)|\\[([0-9]+)\\]").matcher(path);
        while (tokens.find()) node = tokens.group(1) != null ? node.path(tokens.group(1)) : node.path(Integer.parseInt(tokens.group(2)));
        return node;
    }

    private JsonNode read(String path) {
        try (var input = ApiSteps.class.getResourceAsStream(path)) {
            if (input == null) throw new IllegalArgumentException("Missing resource " + path);
            return json.readTree(input);
        } catch (Exception e) { throw new IllegalArgumentException("Cannot read " + path, e); }
    }

    private String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Set " + name + " before running this suite");
        return value;
    }

    public void saveReport() throws Exception { report.save(); }
}
