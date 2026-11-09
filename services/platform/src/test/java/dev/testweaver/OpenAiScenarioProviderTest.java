package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OpenAiScenarioProviderTest {
    final ObjectMapper json=new ObjectMapper();
    ScenarioProvider.Request request() { return new ScenarioProvider.Request("books","review-1","library-cycle",json.createArrayNode(),json.createArrayNode()); }
    @Test void disabledWithoutExplicitKeyAndModel() {
        assertFalse(new OpenAiScenarioProvider(json,"","model").available());
        assertFalse(new OpenAiScenarioProvider(json,"synthetic-key","").available());
    }
    @Test void sendsBoundedJsonRequestAndRetainsUsageWithoutCredential() throws Exception {
        AtomicReference<JsonNode> sent=new AtomicReference<>();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/responses",exchange -> {
            sent.set(json.readTree(exchange.getRequestBody()));
            var envelope=json.createObjectNode().put("id","response-test").put("status","completed");
            envelope.putObject("usage").put("input_tokens",25).put("output_tokens",5);
            envelope.putArray("output").addObject().put("type","message").putArray("content").addObject()
                    .put("type","output_text").put("text",json.createObjectNode().put("name","Draft").toString());
            byte[] response=envelope.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,response.length); exchange.getResponseBody().write(response); exchange.close();
        });
        server.start();
        try {
            var provider=new OpenAiScenarioProvider(json,"synthetic-key","test-model",URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/responses"),Duration.ofSeconds(3));
            var result=provider.generate(request());
            assertEquals("Draft",result.scenario().path("name").asText());
            assertFalse(sent.get().path("store").asBoolean());
            assertEquals(6000,sent.get().path("max_output_tokens").asInt());
            assertEquals("json_object",sent.get().at("/text/format/type").asText());
            assertEquals(25,result.metadata().at("/usage/input_tokens").asInt());
            assertFalse(result.metadata().toString().contains("synthetic-key"));
        } finally { server.stop(0); }
    }
    @Test void rejectsIncompleteRefusedMalformedAndHttpErrorResponses() throws Exception {
        for (String body : new String[]{"{\"status\":\"incomplete\"}","{\"status\":\"completed\",\"output\":[{\"content\":[{\"type\":\"refusal\"}]}]}","invalid JSON","http-error"}) {
            HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/responses",exchange -> {
                exchange.getRequestBody().readAllBytes(); byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(body.equals("http-error") ? 429 : 200,bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
            }); server.start();
            try {
                var provider=new OpenAiScenarioProvider(json,"synthetic-key","test-model",URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/responses"),Duration.ofSeconds(3));
                assertThrows(Exception.class,()->provider.generate(request()));
            } finally { server.stop(0); }
        }
    }
}
