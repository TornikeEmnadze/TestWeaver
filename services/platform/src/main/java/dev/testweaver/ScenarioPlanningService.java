package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
class ScenarioPlanningService {
    private final ObjectMapper json;
    private final FoundationService graph;
    private final JobService jobs;
    private final Map<String,ScenarioProvider> providers=new LinkedHashMap<>();
    ScenarioPlanningService(ObjectMapper json, FoundationService graph, JobService jobs, List<ScenarioProvider> providers) {
        this.json=json;this.graph=graph;this.jobs=jobs; providers.forEach(provider -> this.providers.put(provider.name(),provider));
    }
    List<Map<String,Object>> providers() {
        return providers.values().stream().map(provider -> Map.<String,Object>of("name",provider.name(),"available",provider.available(),"live",!provider.name().equals("fixture"))).toList();
    }
    Map<String,Object> models() throws Exception {
        return ((OpenRouterScenarioProvider)providers.get("openrouter")).models();
    }
    Map<String,Object> reviewFailed(UUID original, JsonNode body, String reviewer, String notes) throws Exception {
        var previous = jobs.job(original);
        if (!"SCENARIO".equals(previous.get("kind")) || !"ERROR".equals(previous.get("status")))
            throw new IllegalArgumentException("Only failed planning output can be submitted through this review route.");
        if (body == null || reviewer == null || reviewer.isBlank() || reviewer.length() > 100
                || notes == null || notes.isBlank() || notes.length() > 4000)
            throw new IllegalArgumentException("Provide the reviewed JSON, reviewer and correction notes (up to 4000 characters).");
        jobs.jobArtifact(original, "provider-output.json");
        JsonNode input = jobs.jobArtifact(original, "planning-input.json");
        JsonNode provider = jobs.jobArtifact(original, "provider.json");
        String project = (String) previous.get("project_id"), snapshot = input.path("snapshot").asText(), workflow = (String) previous.get("workflow");
        graph.requireCurrent(project, snapshot);
        UUID job = jobs.contextJob("SCENARIO", project, workflow);
        try {
            ArrayNode context = json.createArrayNode();
            for (JsonNode bundle : input.path("context"))
                context.add(json.valueToTree(graph.retrieve(project, snapshot, bundle.path("operationId").asText())));
            ObjectNode metadata = json.createObjectNode().put("provider", "manual-review").put("liveCall", false)
                    .put("originalJobId", original.toString()).put("originalProvider", provider.path("provider").asText())
                    .put("originalModel", provider.path("model").asText()).put("reviewer", reviewer).put("corrections", notes);
            save(job, "graph-context.json", context);
            save(job, "reviewed-input.json", body);
            save(job, "provider.json", metadata);
            return jobs.savePlan(job, project, snapshot, workflow, body, context, metadata);
        } catch (Exception e) {
            jobs.fail(job, "Reviewed output failed validation: " + Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName()));
            return Map.of("jobId", job, "status", "ERROR");
        }
    }
    Map<String,Object> plan(String project,String snapshot,String workflow,String providerName) throws Exception {
        return plan(project,snapshot,workflow,providerName,null);
    }
    Map<String,Object> plan(String project,String snapshot,String workflow,String providerName,String model) throws Exception {
        return plan(project, snapshot, workflow, providerName, model, workflow, List.of());
    }
    Map<String,Object> plan(String project, String snapshot, String workflow, String providerName, String model, String objective, List<String> selectedOperations) throws Exception {
        if (objective == null || objective.isBlank() || objective.length() > 2000) throw new IllegalArgumentException("Describe a test objective in 1–2000 characters.");
        if ("api-contract".equals(workflow) && "fixture".equals(providerName)) throw new IllegalArgumentException("Choose a configured live provider for your uploaded API.");
        if (!Set.of("library-cycle","vendor-timeout","api-contract").contains(Objects.requireNonNullElse(workflow,""))) throw new IllegalArgumentException("Unknown planning workflow.");
        ScenarioProvider provider=providers.get(providerName);
        if (provider==null || !provider.available()) throw new IllegalArgumentException("Selected provider is unavailable. Configure it explicitly or choose fixture mode; no fallback is automatic.");
        if (provider instanceof OpenRouterScenarioProvider router) provider=router.select(model);
        else if (model!=null && !model.isBlank()) throw new IllegalArgumentException("Per-job model selection is currently supported through OpenRouter.");
        graph.requireCurrent(project,snapshot);
        UUID job=jobs.contextJob("SCENARIO",project,workflow);
        long start=System.nanoTime();
        String stage="retrieval";
        int providerInvocations=0;
        try {
            ArrayNode context=json.createArrayNode();
            List<String> operations;
            if ("api-contract".equals(workflow)) {
                Set<String> available = new LinkedHashSet<>();
                for (JsonNode node : json.valueToTree(graph.inspect(project, snapshot)).path("nodes"))
                    if (node.path("kind").asText().equals("Operation") && node.path("reviewStatus").asText().equals("APPROVED"))
                        available.add(node.path("id").asText());
                operations = selectedOperations == null || selectedOperations.isEmpty() ? new ArrayList<>(available) : new ArrayList<>(new LinkedHashSet<>(selectedOperations));
                if (operations.isEmpty() || !available.containsAll(operations)) throw new IllegalArgumentException("Select operations from the approved contract.");
            } else operations=workflow.equals("vendor-timeout") ? List.of("importBook") : List.of("createMember","importBook","borrowBook","returnLoan");
            for (int index = 0; index < operations.size(); index++) {
                JsonNode bundle = json.valueToTree(graph.retrieve(project, snapshot, operations.get(index)));
                context.add(bundle);
                if ("api-contract".equals(workflow)) {
                    for (JsonNode path : bundle.path("prerequisites")) for (JsonNode node : path.path("nodes"))
                        if (node.path("kind").asText().equals("Operation") && !operations.contains(node.path("id").asText())) operations.add(node.path("id").asText());
                }
            }
            save(job,"graph-context.json",context);
            ArrayNode feedback=(ArrayNode)jobs.feedbackContext(project,workflow);
            jobs.addVerifiedLessons(job,project,snapshot,workflow,operations,feedback);
            if (context.toString().length()>150000 || feedback.toString().length()>65000) throw new IllegalArgumentException("Context exceeds the planning budget; narrow the graph or reusable feedback first.");
            var request=new ScenarioProvider.Request(project,snapshot,workflow,context,feedback,objective);
            save(job,"planning-input.json",json.valueToTree(request));
            save(job,"provider-attempt.json",json.valueToTree(provider.settings()));
            stage="provider";
            providerInvocations=1;
            var result=provider.generate(request);
            save(job,"provider.json",result.metadata()); save(job,"provider-output.json",result.scenario());
            stage="validation";
            return jobs.savePlan(job,project,snapshot,workflow,result.scenario(),context,result.metadata());
        } catch (Exception e) {
            save(job,"generation-error.json",json.valueToTree(Map.of("provider",provider.name(),"latencyMs",(System.nanoTime()-start)/1_000_000,
                    "errorType",e.getClass().getSimpleName(),"stage",stage,"providerInvocations",providerInvocations,"retryCount",0,"fallbackTriggered",false)));
            jobs.fail(job,"Planning failed: "+Objects.requireNonNullElse(e.getMessage(),e.getClass().getSimpleName()).substring(0,Math.min(1500,Objects.requireNonNullElse(e.getMessage(),e.getClass().getSimpleName()).length())));
            return Map.of("jobId",job,"status","ERROR");
        }
    }
    private void save(UUID job,String name,JsonNode body) { jobs.artifact(job,name,"application/json",body.toPrettyString().getBytes(StandardCharsets.UTF_8)); }
}
