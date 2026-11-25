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
class OpenAiScenarioProvider implements ScenarioProvider {
    static final int MAX_OUTPUT_TOKENS=6000;
    private final ObjectMapper json;
    private final String key, model;
    private final URI endpoint;
    private final HttpClient client;
    private final Duration timeout;

    @Autowired
    OpenAiScenarioProvider(ObjectMapper json,@Value("${AI_OPENAI_API_KEY:}") String key,@Value("${AI_OPENAI_MODEL:}") String model) {
        this(json,key,model,URI.create("https://api.openai.com/v1/responses"),Duration.ofSeconds(90));
    }
    OpenAiScenarioProvider(ObjectMapper json,String key,String model,URI endpoint,Duration timeout) {
        this.json=json;this.key=key;this.model=model;this.endpoint=endpoint;this.timeout=timeout;
        client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    }
    public String name() { return "openai"; }
    public boolean available() { return !key.isBlank() && model.matches("[A-Za-z0-9_.:-]{1,100}"); }
    public java.util.Map<String,Object> settings() {
        return java.util.Map.of("provider", name(), "model", model, "liveCall", true, "promptVersion", ScenarioPrompt.VERSION,
                "timeoutMs", timeout.toMillis(), "maxOutputTokens", MAX_OUTPUT_TOKENS, "retryCount", 0, "fallbackTriggered", false);
    }
    public Result generate(Request input) throws Exception {
        if (!available()) throw new IllegalArgumentException("Configure AI_OPENAI_API_KEY and AI_OPENAI_MODEL to use OpenAI. No fixture fallback is automatic.");
        String instructions=ScenarioPrompt.instructions(input);
        ObjectNode data=ScenarioPrompt.input(json,input);
        String prompt=data.toString();
        if (prompt.length()>230000) throw new IllegalArgumentException("Planning prompt exceeds 230 KB.");
        ObjectNode request=json.createObjectNode().put("model",model).put("instructions",instructions).put("input",prompt)
                .put("store",false).put("max_output_tokens",MAX_OUTPUT_TOKENS);
        request.putObject("text").putObject("format").put("type","json_object");
        long started=System.nanoTime();
        HttpRequest http=HttpRequest.newBuilder(endpoint).timeout(timeout).header("Authorization","Bearer "+key)
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(request.toString())).build();
        HttpResponse<String> response;
        var pending=client.sendAsync(http,HttpResponse.BodyHandlers.ofString());
        try { response=pending.get(timeout.toMillis(),TimeUnit.MILLISECONDS); }
        catch (Exception e) { pending.cancel(true); throw new IllegalStateException("OpenAI request failed or timed out; no automatic retry was made."); }
        if (response.statusCode()!=200) throw new IllegalStateException("OpenAI returned HTTP "+response.statusCode()+"; no automatic retry was made.");
        if (response.body().length()>500000) throw new IllegalStateException("OpenAI response exceeded 500 KB.");
        JsonNode envelope;
        try { envelope=json.readTree(response.body()); } catch (Exception e) { throw new IllegalArgumentException("OpenAI returned malformed response JSON."); }
        if (!envelope.path("status").asText().equals("completed")) throw new IllegalStateException("OpenAI response was incomplete; inspect model/output-token settings.");
        StringBuilder output=new StringBuilder();
        for (JsonNode item : envelope.path("output")) for (JsonNode content : item.path("content")) {
            if (content.path("type").asText().equals("refusal")) throw new IllegalStateException("The provider refused the planning request.");
            if (content.path("type").asText().equals("output_text")) output.append(content.path("text").asText());
        }
        if (output.isEmpty() || output.length()>250000) throw new IllegalStateException("Provider returned empty or oversized scenario content.");
        JsonNode scenario;
        try (var parser=json.getFactory().createParser(output.toString())) {
            parser.enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            scenario=json.readTree(parser);
            if (parser.nextToken()!=null || !scenario.isObject()) throw new IllegalArgumentException();
        } catch (Exception e) { throw new IllegalArgumentException("Provider scenario is not a single valid JSON object."); }
        ObjectNode metadata=json.createObjectNode().put("provider",name()).put("model",model).put("responseId",envelope.path("id").asText())
                .put("promptVersion",ScenarioPrompt.VERSION).put("promptSha256",SeedSnapshot.sha256(instructions+"\n"+prompt))
                .put("maxOutputTokens",MAX_OUTPUT_TOKENS).put("latencyMs",(System.nanoTime()-started)/1_000_000).put("liveCall",true)
                .put("instructions",instructions).put("prompt",prompt).put("store",false);
        metadata.set("usage",envelope.path("usage"));
        return new Result(scenario,metadata);
    }
}
