package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class OpenRouterScenarioProvider implements ScenarioProvider {
    private final ObjectMapper json;
    private final String key,model;
    private final BigDecimal inputCap,outputCap;
    private final URI endpoint,catalog;
    private final Duration timeout;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    @Autowired
    OpenRouterScenarioProvider(ObjectMapper json,@Value("${AI_OPENROUTER_API_KEY:}") String key,
            @Value("${AI_OPENROUTER_MODEL:}") String model,
            @Value("${AI_OPENROUTER_MAX_INPUT_PER_MILLION:0}") BigDecimal inputCap,
            @Value("${AI_OPENROUTER_MAX_OUTPUT_PER_MILLION:0}") BigDecimal outputCap) {
        this(json,key,model,inputCap,outputCap,URI.create("https://openrouter.ai/api/v1/chat/completions"),URI.create("https://openrouter.ai/api/v1/models"),Duration.ofSeconds(90));
    }
    OpenRouterScenarioProvider(ObjectMapper json,String key,String model,BigDecimal inputCap,BigDecimal outputCap,URI endpoint,URI catalog,Duration timeout) {
        if (inputCap.signum()<0 || outputCap.signum()<0) throw new IllegalArgumentException("OpenRouter price limits must be nonnegative.");
        this.json=json; this.key=key; this.model=model; this.inputCap=inputCap; this.outputCap=outputCap; this.endpoint=endpoint; this.catalog=catalog; this.timeout=timeout;
    }
    public String name() { return "openrouter"; }
    public boolean available() { return !key.isBlank(); }
    public Map<String,Object> settings() {
        return Map.of("provider",name(),"model",model,"liveCall",true,"promptVersion",ScenarioPrompt.VERSION,
                "timeoutMs",timeout.toMillis(),"maxOutputTokens",6000,"retryCount",0,"fallbackTriggered",false,
                "priceLimits",Map.of("inputPerMillion",inputCap,"outputPerMillion",outputCap,"request",0));
    }
    OpenRouterScenarioProvider select(String chosen) {
        String selected=chosen==null || chosen.isBlank()?model:chosen;
        if (!selected.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.:-]+") || selected.length()>160 || selected.startsWith("openrouter/"))
            throw new IllegalArgumentException("Choose a specific OpenRouter model. Automatic/random routers are not supported.");
        return new OpenRouterScenarioProvider(json,key,selected,inputCap,outputCap,endpoint,catalog,timeout);
    }
    OpenRouterScenarioProvider freeReviewer(String chosen) {
        return new OpenRouterScenarioProvider(json,key,select(chosen).model,BigDecimal.ZERO,BigDecimal.ZERO,endpoint,catalog,timeout);
    }

    Map<String,Object> models() throws Exception {
        var request=HttpRequest.newBuilder(catalog).timeout(Duration.ofSeconds(15)).GET().build();
        var response=send(request,Duration.ofSeconds(15));
        if (response.statusCode()!=200 || response.body().length()>5_000_000) throw new IllegalStateException("OpenRouter model catalog is unavailable.");
        JsonNode data=json.readTree(response.body()).path("data");
        if (!data.isArray()) throw new IllegalArgumentException("OpenRouter model catalog has an unexpected format.");
        List<Map<String,Object>> choices=new ArrayList<>();
        for (JsonNode item : data) {
            var choice=eligible(item);
            if (choice!=null) choices.add(choice);
        }
        choices.sort(Comparator.comparing(item->(String)item.get("id")));
        return Map.of("models",choices,"inputCapPerMillion",inputCap,"outputCapPerMillion",outputCap,"freeOnly",inputCap.signum()==0 && outputCap.signum()==0);
    }
    private Map<String,Object> eligible(JsonNode item) {
        try {
            String id=item.path("id").asText();
            if (!id.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.:-]+") || id.startsWith("openrouter/") || item.path("context_length").asInt()<16000) return null;
            boolean jsonMode=false;
            for (JsonNode parameter : item.path("supported_parameters")) if (parameter.asText().equals("response_format")) jsonMode=true;
            if (!jsonMode) return null;
            JsonNode architecture=item.path("architecture");
            boolean textInput=false;
            for (JsonNode modality : architecture.path("input_modalities")) if (modality.asText().equals("text")) textInput=true;
            JsonNode outputs=architecture.path("output_modalities");
            if (!textInput || !outputs.isArray() || outputs.size()!=1 || !outputs.path(0).asText().equals("text")) return null;
            JsonNode pricing=item.path("pricing");
            BigDecimal input=new BigDecimal(pricing.path("prompt").asText()).multiply(BigDecimal.valueOf(1_000_000));
            BigDecimal output=new BigDecimal(pricing.path("completion").asText()).multiply(BigDecimal.valueOf(1_000_000));
            if (input.signum()<0 || output.signum()<0 || input.compareTo(inputCap)>0 || output.compareTo(outputCap)>0) return null;
            // Some catalog entries omit request pricing; routing still enforces a zero request-price cap.
            if (pricing.has("request") && new BigDecimal(pricing.path("request").asText()).signum()!=0) return null;
            return Map.of("id",id,"name",item.path("name").asText(id),"contextLength",item.path("context_length").asInt(),
                    "inputPerMillion",input,"outputPerMillion",output);
        } catch (NumberFormatException e) { return null; }
    }
    public Result generate(Request request) throws Exception {
        return generateJson(ScenarioPrompt.input(json,request),ScenarioPrompt.instructions(request),ScenarioPrompt.VERSION,6000);
    }
    public Result generateJson(ObjectNode data,String instructions,String version,int maxOutputTokens) throws Exception {
        if (!available()) throw new IllegalArgumentException("Configure AI_OPENROUTER_API_KEY before making a live request.");
        select(model);
        @SuppressWarnings("unchecked") var choices=(List<Map<String,Object>>)models().get("models");
        var selected=choices.stream().filter(item->item.get("id").equals(model)).findFirst()
                .orElseThrow(()->new IllegalArgumentException("Selected model is unavailable, exceeds the configured price limits, or lacks JSON output support."));
        String prompt=data.toString();
        if (prompt.length()>230000) throw new IllegalArgumentException("Prompt exceeds 230 KB.");
        // A conservative byte-based input bound avoids relying on a guessed tokens-per-character ratio.
        long inputBound=instructions.getBytes(StandardCharsets.UTF_8).length+prompt.getBytes(StandardCharsets.UTF_8).length+1024L;
        if (inputBound+maxOutputTokens>((Number)selected.get("contextLength")).longValue())
            throw new IllegalArgumentException("Choose a model with a larger context window or use a smaller document set.");
        ObjectNode body=json.createObjectNode().put("model",model).put("max_tokens",maxOutputTokens).put("stream",false);
        body.putArray("messages").addObject().put("role","system").put("content",instructions);
        ((ArrayNode)body.path("messages")).addObject().put("role","user").put("content",prompt);
        body.putObject("response_format").put("type","json_object");
        ObjectNode routing=body.putObject("provider").put("allow_fallbacks",false).put("require_parameters",true).put("data_collection","deny");
        routing.putObject("max_price").put("prompt",inputCap).put("completion",outputCap).put("request",0);
        long started=System.nanoTime();
        var http=HttpRequest.newBuilder(endpoint).timeout(timeout).header("Authorization","Bearer "+key).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        var response=send(http,timeout);
        if (response.statusCode()!=200) throw new IllegalStateException("OpenRouter returned HTTP "+response.statusCode()+"; no retry or fallback was made.");
        if (response.body().length()>500000) throw new IllegalArgumentException("OpenRouter response exceeded 500 KB.");
        JsonNode envelope=json.readTree(response.body()), choice=envelope.path("choices").path(0);
        if (envelope.has("error") || !choice.path("finish_reason").asText().equals("stop") || !choice.path("message").path("refusal").asText("").isBlank())
            throw new IllegalArgumentException("OpenRouter refused, truncated or failed the request.");
        String text=choice.path("message").path("content").asText("");
        if (text.isBlank() || text.length()>250000) throw new IllegalArgumentException("OpenRouter returned empty or oversized JSON.");
        JsonNode output;
        try (var parser=json.getFactory().createParser(text)) {
            parser.enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            output=json.readTree(parser);
            if (output==null || !output.isObject() || parser.nextToken()!=null) throw new IllegalArgumentException("OpenRouter must return one JSON object.");
        }
        ObjectNode metadata=json.createObjectNode().put("provider",name()).put("model",model).put("returnedModel",envelope.path("model").asText())
                .put("upstreamProvider",envelope.path("provider").asText()).put("responseId",envelope.path("id").asText())
                .put("promptVersion",version).put("promptSha256",SeedSnapshot.sha256(instructions+"\n"+prompt)).put("instructions",instructions).put("prompt",prompt)
                .put("maxOutputTokens",maxOutputTokens).put("latencyMs",(System.nanoTime()-started)/1_000_000).put("liveCall",true)
                .put("retryCount",0).put("fallbackTriggered",false).put("inputTokenUpperBound",inputBound);
        metadata.set("routing",routing); metadata.set("catalogModel",json.valueToTree(selected)); metadata.set("usage",envelope.path("usage"));
        return new Result(output,metadata);
    }
    private HttpResponse<String> send(HttpRequest request,Duration deadline) throws Exception {
        var pending=client.sendAsync(request,HttpResponse.BodyHandlers.ofString());
        try { return pending.get(deadline.toMillis(),TimeUnit.MILLISECONDS); }
        catch (Exception e) { pending.cancel(true); throw new IllegalStateException("OpenRouter request failed or timed out; no automatic retry was made."); }
    }
}
