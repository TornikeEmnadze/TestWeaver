package dev.testweaver;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

interface ScenarioProvider {
    record Request(String project, String snapshot, String workflow, JsonNode context, JsonNode feedback, String objective) {
        Request(String project, String snapshot, String workflow, JsonNode context, JsonNode feedback) {
            this(project, snapshot, workflow, context, feedback, workflow);
        }
    }
    record Result(JsonNode scenario, JsonNode metadata) {}
    String name();
    boolean available();
    default java.util.Map<String,Object> settings() {
        return java.util.Map.of("provider", name(), "liveCall", false, "retryCount", 0, "fallbackTriggered", false);
    }
    Result generate(Request request) throws Exception;
    default Result generateJson(ObjectNode data, String instructions, String version, int maxOutputTokens) throws Exception {
        throw new IllegalArgumentException("This provider does not support document extraction.");
    }
}
