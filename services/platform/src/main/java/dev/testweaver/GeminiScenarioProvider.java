package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class GeminiScenarioProvider implements ScenarioProvider {
    private final ObjectMapper json;
    private final String key,model;
    private final URI endpoint;
    private final Duration timeout;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    @Autowired
    GeminiScenarioProvider(ObjectMapper json,@Value("${AI_GEMINI_API_KEY:}") String key,@Value("${AI_GEMINI_MODEL:gemini-3.1-flash-lite}") String model) {
        this(json,key,model,URI.create("https://generativelanguage.googleapis.com/v1beta/models/"+safeModel(model)+":generateContent"),Duration.ofSeconds(90));
    }
    GeminiScenarioProvider(ObjectMapper json,String key,String model,URI endpoint,Duration timeout) { this.json=json;this.key=key;this.model=model;this.endpoint=endpoint;this.timeout=timeout; }
    private static String safeModel(String model) {
        if (!model.matches("[A-Za-z0-9_.-]{1,100}")) throw new IllegalArgumentException("Invalid Gemini model ID.");
        return model;
    }
    public String name() { return "gemini"; }
    public boolean available() { return !key.isBlank(); }
    public java.util.Map<String,Object> settings() {
        return java.util.Map.of("provider", name(), "model", model, "liveCall", true, "promptVersion", ScenarioPrompt.VERSION,
                "timeoutMs", timeout.toMillis(), "maxOutputTokens", 6000, "retryCount", 0, "fallbackTriggered", false);
    }
    public Result generate(Request input) throws Exception {
        return generateJson(ScenarioPrompt.input(json,input), ScenarioPrompt.instructions(), ScenarioPrompt.VERSION);
    }
    Result generateJson(ObjectNode data, String instructions, String promptVersion) throws Exception {
        return generateJson(data,instructions,promptVersion,6000);
    }
    public Result generateJson(ObjectNode data, String instructions, String promptVersion, int maxOutputTokens) throws Exception {
        if (!available()) throw new IllegalArgumentException("Configure AI_GEMINI_API_KEY from a free-tier Google AI Studio project. No provider fallback is automatic.");
        String prompt=data.toString();
        if (prompt.length()>230000) throw new IllegalArgumentException("Planning prompt exceeds 230 KB.");
        ObjectNode request=json.createObjectNode();
        request.putObject("systemInstruction").putArray("parts").addObject().put("text",instructions);
        request.putArray("contents").addObject().put("role","user").putArray("parts").addObject().put("text",prompt);
        request.putObject("generationConfig").put("responseMimeType","application/json").put("maxOutputTokens",maxOutputTokens).put("candidateCount",1);
        long started=System.nanoTime();
        HttpRequest http=HttpRequest.newBuilder(endpoint).timeout(timeout).header("x-goog-api-key",key).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(request.toString())).build();
        var pending=client.sendAsync(http,HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> response;
        try { response=pending.get(timeout.toMillis(),TimeUnit.MILLISECONDS); }
        catch (Exception e) { pending.cancel(true); throw new IllegalStateException("Gemini request failed or timed out; no automatic retry was made."); }
        if (response.statusCode()!=200) throw new IllegalStateException("Gemini returned HTTP "+response.statusCode()+". Check the free-tier key, model access and quota; no paid fallback was attempted.");
        if (response.body().length()>500000) throw new IllegalStateException("Gemini response exceeded 500 KB.");
        JsonNode envelope;
        try { envelope=json.readTree(response.body()); } catch (Exception e) { throw new IllegalArgumentException("Gemini returned malformed response JSON."); }
        JsonNode candidate=envelope.path("candidates").path(0);
        if (!candidate.path("finishReason").asText().equals("STOP")) throw new IllegalStateException("Gemini response was blocked or incomplete; no automatic retry was made.");
        StringBuilder output=new StringBuilder();
        for (JsonNode part : candidate.path("content").path("parts")) if (part.has("text") && !part.path("thought").asBoolean()) output.append(part.path("text").asText());
        if (output.isEmpty() || output.length()>250000) throw new IllegalArgumentException("Gemini returned empty or oversized scenario content.");
        JsonNode scenario;
        try (var parser=json.getFactory().createParser(output.toString())) {
            parser.enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            scenario=json.readTree(parser);
            if (parser.nextToken()!=null || !scenario.isObject()) throw new IllegalArgumentException();
        } catch (Exception e) { throw new IllegalArgumentException("Gemini scenario is not a single valid JSON object."); }
        ObjectNode metadata=json.createObjectNode().put("provider",name()).put("model",model).put("modelVersion",envelope.path("modelVersion").asText())
                .put("promptVersion",promptVersion).put("promptSha256",SeedSnapshot.sha256(instructions+"\n"+prompt))
                .put("maxOutputTokens",maxOutputTokens).put("latencyMs",(System.nanoTime()-started)/1_000_000).put("liveCall",true).put("instructions",instructions).put("prompt",prompt);
        metadata.set("usage",envelope.path("usageMetadata"));
        return new Result(scenario,metadata);
    }
}
