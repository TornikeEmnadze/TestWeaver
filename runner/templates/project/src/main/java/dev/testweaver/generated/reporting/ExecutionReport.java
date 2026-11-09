package dev.testweaver.generated.reporting;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class ExecutionReport {
    private final ObjectMapper json = new ObjectMapper();
    private final String runId;
    private final long started = System.nanoTime();
    private final List<ObjectNode> results = new ArrayList<>();
    private String scenarioId;
    private int version;
    private List<String> stepIds = List.of();
    private ObjectNode current;

    public ExecutionReport(String runId) { this.runId = runId; }

    public void scenario(String id, int version, List<String> steps) {
        this.scenarioId = id;
        this.version = version;
        this.stepIds = List.copyOf(steps);
    }

    public <T> T step(String id, String type, List<String> sources, Action<T> action) throws Exception {
        if (current != null) throw new IllegalStateException("Nested report step");
        current = json.createObjectNode().put("id", id).put("type", type);
        current.set("sourceRefs", json.valueToTree(sources));
        results.add(current);
        long start = System.nanoTime();
        try {
            T result = action.run();
            current.put("status", "PASSED");
            return result;
        } catch (AssertionError failure) {
            current.put("status", "FAILED").put("message", safe(failure.getMessage()));
            throw failure;
        } catch (Exception failure) {
            current.put("status", "ERROR").put("message", failure.getClass().getSimpleName());
            throw failure;
        } finally {
            current.put("durationMs", (System.nanoTime() - start) / 1_000_000);
            current = null;
            save();
        }
    }

    public void http(String operation, Object request, int expectedStatus, int actualStatus, String body) throws Exception {
        current.put("operationId", operation).put("expectedStatus", expectedStatus).put("actualStatus", actualStatus);
        current.set("request", json.valueToTree(request));
        if (body.length() > 100000) throw new IllegalStateException("Response exceeded evidence size limit");
        current.set("response", json.readTree(body));
    }

    public void database(String queryId, Object parameters, Object actual) {
        current.put("queryId", queryId);
        current.set("parameters", json.valueToTree(parameters));
        current.set("actual", json.valueToTree(actual));
    }

    public void assertion(String path, Object expected, Object actual) {
        current.put("assertionPath", path);
        current.set("expected", json.valueToTree(expected));
        current.set("assertedActual", json.valueToTree(actual));
    }

    public void attempt(int count) { current.put("attempts", count); }

    public void save() throws Exception {
        if (scenarioId == null) return;
        String outcome = results.stream().anyMatch(r -> r.path("status").asText().equals("ERROR")) ? "ERROR"
                : results.stream().anyMatch(r -> r.path("status").asText().equals("FAILED")) ? "FAILED"
                : results.size() == stepIds.size() ? "PASSED" : "ERROR";
        ObjectNode report = json.createObjectNode().put("status", outcome).put("runId", runId)
                .put("scenarioId", scenarioId).put("scenarioVersion", version).put("vendorMode", "stub-v1")
                .put("durationMs", (System.nanoTime() - started) / 1_000_000);
        var steps = report.putArray("steps");
        for (String id : stepIds) {
            var result = results.stream().filter(row -> row.path("id").asText().equals(id)).findFirst();
            if (result.isPresent()) steps.add(result.get());
            else steps.addObject().put("id", id).put("status", "SKIPPED");
        }
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/results.json"), json.writerWithDefaultPrettyPrinter().writeValueAsString(report));
    }

    private String safe(String message) {
        if (message == null) return "Assertion failed";
        String password = System.getenv("DB_PASSWORD");
        if (password != null && !password.isBlank()) message = message.replace(password, "[redacted]");
        return message.substring(0, Math.min(message.length(), 1000));
    }

    @FunctionalInterface public interface Action<T> { T run() throws Exception; }
}
