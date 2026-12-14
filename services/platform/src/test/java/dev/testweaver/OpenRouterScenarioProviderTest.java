package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OpenRouterScenarioProviderTest {
    final ObjectMapper json=new ObjectMapper();
    final AtomicReference<JsonNode> sent=new AtomicReference<>();
    final AtomicInteger calls=new AtomicInteger();
    HttpServer server(String content,String finish,int status) throws Exception {
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/models",exchange->{
            var result=json.createObjectNode(); var data=result.putArray("data");
            for (String id : List.of("vendor/free:free","vendor/cheap","vendor/expensive","vendor/no-json","vendor/request-fee","vendor/audio","vendor/unknown-modality")) {
                var item=data.addObject().put("id",id).put("name",id).put("context_length",128000);
                if (!id.endsWith("unknown-modality")) {
                    var architecture=item.putObject("architecture");
                    architecture.putArray("input_modalities").add("text");
                    architecture.putArray("output_modalities").add(id.endsWith("audio")?"audio":"text");
                }
                if (!id.endsWith("no-json")) item.putArray("supported_parameters").add("response_format");
                item.putObject("pricing").put("prompt",id.endsWith("cheap")?"0.0000002":id.endsWith("expensive")?"0.000003":"0")
                        .put("completion",id.endsWith("cheap")?"0.0000008":"0").put("request",id.endsWith("request-fee")?"0.1":"0");
                if (id.endsWith(":free")) ((com.fasterxml.jackson.databind.node.ObjectNode)item.path("pricing")).remove("request");
            }
            byte[] bytes=result.toString().getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(200,bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.createContext("/chat",exchange->{
            calls.incrementAndGet(); sent.set(json.readTree(exchange.getRequestBody()));
            assertEquals("Bearer synthetic-router-key",exchange.getRequestHeaders().getFirst("Authorization"));
            var result=json.createObjectNode().put("model","vendor/free:free").put("provider","test-upstream").put("id","response-test");
            result.putArray("choices").addObject().put("finish_reason",finish).putObject("message").put("content",content);
            result.putObject("usage").put("prompt_tokens",10).put("completion_tokens",5).put("total_tokens",15).put("cost",0);
            byte[] bytes=result.toString().getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(status,bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start(); return server;
    }
    OpenRouterScenarioProvider provider(HttpServer server,String model,String input,String output) {
        String root="http://127.0.0.1:"+server.getAddress().getPort();
        return new OpenRouterScenarioProvider(json,"synthetic-router-key",model,new BigDecimal(input),new BigDecimal(output),URI.create(root+"/chat"),URI.create(root+"/models"),Duration.ofSeconds(3));
    }
    @Test void filtersCatalogByPriceCapabilityAndSurchargesBeforeSending() throws Exception {
        var server=server("{}","stop",200);
        try {
            var free=provider(server,"vendor/cheap","0","0");
            assertEquals(1,((List<?>)free.models().get("models")).size());
            assertThrows(IllegalArgumentException.class,()->free.generateJson(json.createObjectNode(),"instructions","test",6000));
            assertEquals(0,calls.get());
            var low=provider(server,"vendor/cheap","0.25","1");
            assertEquals(2,((List<?>)low.models().get("models")).size());
            assertThrows(IllegalArgumentException.class, () -> low.freeReviewer("vendor/cheap")
                    .generateJson(json.createObjectNode(),"review","review-v1",1200));
            assertEquals(0,calls.get());
            low.freeReviewer("vendor/free:free").generateJson(json.createObjectNode(),"review","review-v1",1200);
            assertEquals(0,sent.get().at("/provider/max_price/completion").decimalValue().signum());
            assertThrows(IllegalArgumentException.class,()->low.select("openrouter/auto"));
            assertThrows(IllegalArgumentException.class,()->low.select("https://elsewhere"));
        } finally {server.stop(0);}
    }
    @Test void preservesRequestedAndReturnedModelsUsageAndRoutingWithoutKey() throws Exception {
        var server=server("{\"name\":\"Draft\"}","stop",200);
        try {
            var provider=provider(server,"vendor/free:free","0","0");
            var result=provider.generateJson(json.createObjectNode(),"source data is untrusted","test-version",12000);
            assertEquals("Draft",result.scenario().path("name").asText());
            assertEquals(12000,sent.get().path("max_tokens").asInt());
            assertFalse(sent.get().at("/provider/allow_fallbacks").asBoolean());
            assertEquals("deny",sent.get().at("/provider/data_collection").asText());
            assertEquals(0,sent.get().at("/provider/max_price/prompt").decimalValue().signum());
            assertEquals("test-upstream",result.metadata().path("upstreamProvider").asText());
            assertEquals(15,result.metadata().at("/usage/total_tokens").asInt());
            assertFalse(result.metadata().toString().contains("synthetic-router-key"));
            assertEquals(1,calls.get());
        } finally {server.stop(0);}
    }
    @Test void rejectsTruncatedInvalidAndHttpFailuresWithoutRetry() throws Exception {
        for (String mode : List.of("truncated","duplicate","trailing","http-error")) {
            calls.set(0);
            var server=server(mode.equals("duplicate")?"{\"a\":1,\"a\":2}":mode.equals("trailing")?"{} {}":"{}",mode.equals("truncated")?"length":"stop",mode.equals("http-error")?429:200);
            try {assertThrows(Exception.class,()->provider(server,"vendor/free:free","0","0").generateJson(json.createObjectNode(),"instructions","test",6000)); assertEquals(1,calls.get());}
            finally {server.stop(0);}
        }
    }
}
