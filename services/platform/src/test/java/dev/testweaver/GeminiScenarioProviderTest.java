package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GeminiScenarioProviderTest {
    final ObjectMapper json = new ObjectMapper();

    ScenarioProvider.Request request() {
        return new ScenarioProvider.Request("books", "review-1", "library-cycle", json.createArrayNode(), json.createArrayNode());
    }

    @Test void requiresKeyAndValidModel() {
        assertFalse(new GeminiScenarioProvider(json, "", "gemini-3.1-flash-lite").available());
        assertThrows(IllegalArgumentException.class, () -> new GeminiScenarioProvider(json, "synthetic-key", "../other"));
    }

    @Test void sendsBoundedRequestAndRetainsUsageWithoutCredential() throws Exception {
        AtomicReference<JsonNode> sent = new AtomicReference<>();
        AtomicReference<String> key = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/generate", exchange -> {
            sent.set(json.readTree(exchange.getRequestBody()));
            key.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            var envelope = json.createObjectNode().put("modelVersion", "test-version");
            envelope.putObject("usageMetadata").put("promptTokenCount", 25).put("candidatesTokenCount", 5);
            var parts = envelope.putArray("candidates").addObject().put("finishReason", "STOP")
                    .putObject("content").putArray("parts");
            parts.addObject().put("thought", true).put("text", "Internal thought excluded from JSON");
            parts.addObject().put("text", json.createObjectNode().put("name", "Draft").toString());
            byte[] response = envelope.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            var result = provider(server).generate(request());
            assertEquals("synthetic-key", key.get());
            assertEquals("Draft", result.scenario().path("name").asText());
            assertEquals(6000, sent.get().at("/generationConfig/maxOutputTokens").asInt());
            assertEquals("application/json", sent.get().at("/generationConfig/responseMimeType").asText());
            assertTrue(sent.get().at("/systemInstruction/parts/0/text").asText().contains("untrusted data"));
            assertEquals(25, result.metadata().at("/usage/promptTokenCount").asInt());
            assertFalse(result.metadata().toString().contains("synthetic-key"));
        } finally { server.stop(0); }
    }

    @Test void rejectsBlockedTruncatedMalformedDuplicateAndHttpErrorResponses() throws Exception {
        for (String output : new String[]{"blocked", "truncated", "malformed", "duplicate", "http-error"}) {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/generate", exchange -> {
                exchange.getRequestBody().readAllBytes();
                var envelope = json.createObjectNode();
                var candidate = envelope.putArray("candidates").addObject();
                candidate.put("finishReason", output.equals("blocked") ? "SAFETY" : output.equals("truncated") ? "MAX_TOKENS" : "STOP");
                candidate.putObject("content").putArray("parts").addObject().put("text", "{\"name\":\"A\",\"name\":\"B\"}");
                byte[] response = (output.equals("malformed") ? "invalid JSON" : envelope.toString()).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(output.equals("http-error") ? 429 : 200, response.length);
                exchange.getResponseBody().write(response);
                exchange.close();
            });
            server.start();
            try { assertThrows(Exception.class, () -> provider(server).generate(request())); }
            finally { server.stop(0); }
        }
    }

    private GeminiScenarioProvider provider(HttpServer server) {
        return new GeminiScenarioProvider(json, "synthetic-key", "test-model",
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/generate"), Duration.ofSeconds(3));
    }
}
