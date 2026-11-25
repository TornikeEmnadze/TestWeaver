package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class GraphReviewService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final FoundationService graph;
    private final GraphReviewBuilder builder;
    private final JobService jobs;
    private final TransactionTemplate tx;
    private final GeminiScenarioProvider gemini;
    private final OpenRouterScenarioProvider openrouter;
    GraphReviewService(JdbcTemplate db, ObjectMapper json, FoundationService graph, GraphReviewBuilder builder, JobService jobs, TransactionTemplate tx, GeminiScenarioProvider gemini, OpenRouterScenarioProvider openrouter) {
        this.db=db; this.json=json; this.graph=graph; this.builder=builder; this.jobs=jobs; this.tx=tx; this.gemini=gemini; this.openrouter=openrouter;
    }

    Map<String,Object> extract(String project, String snapshot) throws Exception {
        return extract(project,snapshot,"gemini",null);
    }
    Map<String,Object> extract(String project, String snapshot, String providerName, String model) throws Exception {
        ScenarioProvider provider;
        if (providerName==null || providerName.equals("gemini")) {
            if (model!=null && !model.isBlank()) throw new IllegalArgumentException("Use OpenRouter for per-job model selection.");
            provider=gemini;
        } else if (providerName.equals("openrouter")) provider=openrouter.select(model);
        else throw new IllegalArgumentException("Choose Gemini or OpenRouter for document extraction.");
        if (!provider.available()) throw new IllegalArgumentException("Configure the selected extraction provider; no fixture fallback is automatic.");
        var draft=draft(project,snapshot);
        if (!Boolean.TRUE.equals(draft.get("currentSource"))) throw stale();
        var sourceMap=sources(project,snapshot);
        JsonNode parsed=json.readTree((String)sourceSnapshot(project,snapshot).get("canonical_json"));
        ObjectNode prompt=json.createObjectNode().put("project",project).put("sourceSnapshot",snapshot);
        ArrayNode documents=prompt.putArray("documents"), operations=prompt.putArray("operations");
        for (JsonNode info : parsed.path("nodes")) {
            if (!info.path("kind").asText().equals("SourceDocumentVersion")) continue;
            var source = sourceMap.get(info.path("id").asText());
            ObjectNode document=documents.addObject().put("documentId",source.id()).put("name",info.path("name").asText())
                    .put("kind",info.path("documentKind").asText()).put("sha256",source.hash());
            ArrayNode lines=document.putArray("lines");
            String[] body=source.body().split("\n",-1);
            for (int line=0;line<body.length;line++) lines.addObject().put("line",line+1).put("text",body[line]);
        }
        ArrayNode existing = prompt.putArray("existingNodes");
        for (JsonNode node : parsed.path("nodes")) {
            existing.addObject().put("id",node.path("id").asText()).put("kind",node.path("kind").asText());
            if (node.path("kind").asText().equals("Operation"))
                operations.addObject().put("id",node.path("id").asText()).put("method",node.path("method").asText()).put("path",node.path("path").asText());
        }
        ObjectNode mappings = prompt.putObject("dbMappings");
        for (JsonNode node : parsed.path("nodes")) if (node.has("mappingJson")) mappings.set(node.path("id").asText(), json.readTree(node.path("mappingJson").asText()));
        if (sourceMap.values().stream().anyMatch(source -> source.body().equals(libraryRules())))
            mappings.setAll((ObjectNode)json.readTree(SeedSnapshot.resource("library/db-checks.json")).path("queries"));
        prompt.set("feedback",jobs.feedbackContext(project,"graph-review"));
        if (prompt.toString().length()>200000) throw new IllegalArgumentException("Extraction exceeds the 200 KB prompt budget. Import a smaller document set.");
        UUID job=jobs.contextJob("EXTRACTION",project,"graph-review");
        long started=System.nanoTime();
        String stage="provider";
        ObjectNode review=null;
        try {
            save(job,"extraction-input.json",prompt);
            ObjectNode attempt=json.valueToTree(provider.settings()); attempt.put("promptVersion",ExtractionPrompt.VERSION).put("maxOutputTokens",12000);
            save(job,"provider-attempt.json",attempt);
            var result=provider.generateJson(prompt,ExtractionPrompt.instructions(),ExtractionPrompt.VERSION,12000);
            save(job,"provider.json",result.metadata()); save(job,"provider-output.json",result.scenario());
            stage="validation";
            JsonNode output=result.scenario();
            if (!output.path("nodes").isArray() || !output.path("edges").isArray() || !output.path("conflicts").isArray() || output.path("conflicts").size()>100)
                throw new IllegalArgumentException("Extraction requires bounded nodes, edges and conflicts arrays.");
            review=((ObjectNode)draft.get("review")).deepCopy();
            for (String field : List.of("nodes","edges","conflicts")) review.set(field,output.path(field).deepCopy());
            ArrayNode conflicts=(ArrayNode)review.path("conflicts");
            for (JsonNode conflict : conflicts) if (!conflict.isTextual() || conflict.asText().isBlank() || conflict.asText().length()>2000)
                throw new IllegalArgumentException("Each conflict must be a short explanation.");
            EvidenceConflicts.detect(review).forEach(conflicts::add);
            // Validate source ranges, endpoints and mappings without rejecting reviewable disagreements.
            ObjectNode structural=review.deepCopy(); structural.putArray("conflicts");
            var candidateGraph = builder.build(project,"candidate-validation",parsed,structural,sourceMap,true);
            var coverageNotes = ExtractionCoverage.notes(candidateGraph,json);
            if (!snapshot.equals(state(project).get("source_snapshot_id"))) throw stale();
            save(job,"candidate-review.json",review);
            var summary=json.createObjectNode().put("mode","AI_EXTRACTION").put("provider",provider.name()).put("sourceSnapshotId",snapshot)
                    .put("candidateNodes",review.path("nodes").size()).put("conflicts",conflicts.size()).put("requiresReview",true);
            summary.set("coverageNotes",json.valueToTree(coverageNotes));
            jobs.finish(job,"PASSED",summary);
            return Map.of("jobId",job,"review",review,"mode","AI_EXTRACTION","coverageNotes",coverageNotes);
        } catch (Exception e) {
            save(job,"generation-error.json",json.valueToTree(Map.of("provider",provider.name(),"stage",stage,"errorType",e.getClass().getSimpleName(),"retryCount",0,"fallbackTriggered",false,"providerInvocations",1,"latencyMs",(System.nanoTime()-started)/1_000_000)));
            jobs.fail(job,"Extraction failed: "+Objects.requireNonNullElse(e.getMessage(),e.getClass().getSimpleName()).substring(0,Math.min(1500,Objects.requireNonNullElse(e.getMessage(),e.getClass().getSimpleName()).length())));
            if (review!=null) {
                ((ArrayNode)review.path("conflicts")).add("Validation requires correction: "+Objects.requireNonNullElse(e.getMessage(),e.getClass().getSimpleName()));
                save(job,"candidate-review.json",review);
                return Map.of("jobId",job,"status","ERROR","review",review,"mode","AI_EXTRACTION");
            }
            return Map.of("jobId",job,"status","ERROR");
        }
    }

    private static String libraryRules() {
        try { return SeedSnapshot.resource("library/business-rules.md"); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    Map<String,Object> draft(String project, String snapshot) throws Exception {
        var row = sourceSnapshot(project,snapshot);
        graph.inspect(project,snapshot);
        var state = state(project);
        ObjectNode input = json.createObjectNode();
        input.put("sourceHash",(String) row.get("content_sha256"));
        input.set("expectedActiveSnapshotId",json.valueToTree(state.get("active_snapshot_id")));
        input.put("reviewer","local-user"); input.putArray("nodes"); input.putArray("edges"); input.putArray("conflicts");
        return Map.of("review",input,"sourceSnapshotId",snapshot,"currentSource",snapshot.equals(state.get("source_snapshot_id")),
                "documents",json.readTree((String) row.get("documents")),"mode","MANUAL_REVIEW");
    }

    Map<String,Object> extractFixture(String project, String snapshot) throws Exception {
        var draft = draft(project,snapshot);
        if (!Boolean.TRUE.equals(draft.get("currentSource"))) throw stale();
        ObjectNode review = ((ObjectNode) draft.get("review")).deepCopy();
        var sources = sources(project,snapshot);
        String fixtureHash = SeedSnapshot.sha256(SeedSnapshot.resource("library/business-rules.md"));
        var matches = sources.values().stream().filter(source -> source.hash().equals(fixtureHash)).toList();
        if (matches.size()!=1) throw new IllegalArgumentException("The fixture extractor requires exactly one unchanged library business-rules.md document. Use manual review for other documents.");
        var source = matches.getFirst();
        UUID job = jobs.contextJob("EXTRACTION",project,"graph-review");
        try {
            JsonNode fixture = json.readTree(SeedSnapshot.resource("library/snapshot.json"));
            for (JsonNode node : fixture.path("nodes")) {
                if (Set.of("Operation","SourceDocumentVersion").contains(node.path("kind").asText())) continue;
                ObjectNode candidate = candidate(node,source);
                candidate.put("kind",node.path("kind").asText());
                ((ArrayNode)review.path("nodes")).add(candidate);
            }
            for (JsonNode edge : fixture.path("edges")) {
                if (edge.path("type").asText().equals("DERIVED_FROM")) continue;
                ObjectNode candidate = candidate(edge,source);
                for (String field : List.of("type","from","to")) candidate.set(field,edge.path(field));
                ((ArrayNode)review.path("edges")).add(candidate);
            }
            var metadata = json.createObjectNode().put("provider","fixture").put("model","library-rules-v1").put("promptVersion","fixture-extraction-v1")
                    .put("mode","FIXTURE_EXTRACTION").put("sourceSnapshotId",snapshot).put("sourceHash",review.path("sourceHash").asText()).put("liveCall",false);
            tx.executeWithoutResult(status -> {
                save(job,"candidate-review.json",review); save(job,"provider.json",metadata);
                jobs.finish(job,"PASSED",metadata);
            });
            return Map.of("jobId",job,"review",review,"mode","FIXTURE_EXTRACTION");
        } catch (Exception e) { jobs.fail(job,"Fixture extraction failed; inspect source documents and operation IDs."); throw e; }
    }

    private ObjectNode candidate(JsonNode fact, GraphReviewBuilder.Source source) {
        int line = fact.path("line").asInt();
        return json.createObjectNode().put("id",fact.path("id").asText()).put("documentId",source.id())
                .put("lineStart",line).put("lineEnd",line).put("statement",source.body().split("\n",-1)[line-1]);
    }

    Map<String,Object> approve(String project, String sourceSnapshot, JsonNode input) throws Exception {
        if (input.toString().length()>500000 || !input.path("reviewer").isTextual() || input.path("reviewer").asText().isBlank() || input.path("reviewer").asText().length()>100)
            throw new IllegalArgumentException("Review needs a reviewer (1–100 characters) and must be below 500 KB.");
        var row = sourceSnapshot(project,sourceSnapshot);
        if (!Objects.equals(row.get("content_sha256"),input.path("sourceHash").asText())) throw stale();
        graph.inspect(project,sourceSnapshot);
        String snapshot = "review-"+UUID.randomUUID();
        ObjectNode canonical = builder.build(project,snapshot,json.readTree((String)row.get("canonical_json")),input,sources(project,sourceSnapshot));
        String hash = SeedSnapshot.sha256(canonical.toString());
        String expected = input.path("expectedActiveSnapshotId").isNull() ? null : input.path("expectedActiveSnapshotId").asText(null);
        UUID job = tx.execute(status -> {
            var state = lockedState(project);
            if (!sourceSnapshot.equals(state.get("source_snapshot_id")) || !Objects.equals(expected,state.get("active_snapshot_id"))) throw stale();
            UUID id = jobs.contextJob("REVIEW",project,"graph-review");
            db.update("INSERT INTO context_snapshot(project_id,id,content_sha256,canonical_json) VALUES (?,?,?,?::jsonb)",project,snapshot,hash,canonical.toString());
            db.update("INSERT INTO graph_review(project_id,snapshot_id,source_snapshot_id,expected_active_snapshot_id,job_id,reviewer,review_input) VALUES (?,?,?,?,?,?,?::jsonb)",
                    project,snapshot,sourceSnapshot,expected,id,input.path("reviewer").asText(),input.toString());
            save(id,"review.json",input); save(id,"context-snapshot.json",canonical);
            return id;
        });
        return activate(project,snapshot,sourceSnapshot,expected,job);
    }

    Map<String,Object> retry(String project, String snapshot) throws Exception {
        var rows=db.queryForList("SELECT source_snapshot_id,expected_active_snapshot_id,review_input::text FROM graph_review WHERE project_id=? AND snapshot_id=?",project,snapshot);
        if (rows.isEmpty()) throw new FoundationService.MissingContext();
        var row=rows.getFirst();
        String source=(String)row.get("source_snapshot_id"), expected=(String)row.get("expected_active_snapshot_id");
        var state=state(project);
        if (!source.equals(state.get("source_snapshot_id")) || (!Objects.equals(expected,state.get("active_snapshot_id")) && !snapshot.equals(state.get("active_snapshot_id")))) throw stale();
        UUID job=jobs.contextJob("REVIEW",project,"graph-review");
        save(job,"review.json",json.readTree((String)row.get("review_input")));
        return activate(project,snapshot,source,expected,job);
    }

    private Map<String,Object> activate(String project, String snapshot, String source, String expected, UUID job) throws Exception {
        try {
            graph.projectStored(project,snapshot);
            return tx.execute(status -> {
                var state=lockedState(project);
                if (!source.equals(state.get("source_snapshot_id")) || (!Objects.equals(expected,state.get("active_snapshot_id")) && !snapshot.equals(state.get("active_snapshot_id")))) throw stale();
                db.update("UPDATE project_context_state SET active_snapshot_id=? WHERE project_id=?",snapshot,project);
                var result=Map.<String,Object>of("jobId",job,"projectId",project,"snapshotId",snapshot,"importStatus","READY","reviewStatus","APPROVED");
                save(job,"review-result.json",json.valueToTree(result)); jobs.finish(job,"PASSED",json.valueToTree(result));
                return result;
            });
        } catch (ResponseStatusException e) { jobs.fail(job,"Review became stale before activation. Reload the current source and review again."); throw e;
        } catch (Exception e) {
            jobs.fail(job,"Reviewed facts were saved, but projection failed. Retry this review when Neo4j is available.");
            return Map.of("jobId",job,"projectId",project,"snapshotId",snapshot,"importStatus","FAILED","reviewStatus","PENDING_PROJECTION");
        }
    }

    Map<String,Object> state(String project) {
        var rows=db.queryForList("SELECT project_id,source_snapshot_id,active_snapshot_id FROM project_context_state WHERE project_id=?",project);
        if (rows.isEmpty()) throw new FoundationService.MissingContext();
        return rows.getFirst();
    }
    private Map<String,Object> lockedState(String project) {
        var rows=db.queryForList("SELECT source_snapshot_id,active_snapshot_id FROM project_context_state WHERE project_id=? FOR UPDATE",project);
        if (rows.isEmpty()) throw new FoundationService.MissingContext();
        return rows.getFirst();
    }
    private Map<String,Object> sourceSnapshot(String project, String snapshot) {
        var rows=db.queryForList("SELECT s.content_sha256,s.canonical_json::text,i.documents::text FROM context_snapshot s JOIN document_import i ON i.project_id=s.project_id AND i.snapshot_id=s.id WHERE s.project_id=? AND s.id=?",project,snapshot);
        if (rows.isEmpty()) throw new FoundationService.MissingContext();
        return rows.getFirst();
    }
    private Map<String,GraphReviewBuilder.Source> sources(String project, String snapshot) throws Exception {
        var result=new LinkedHashMap<String,GraphReviewBuilder.Source>();
        for (JsonNode doc : json.readTree((String)sourceSnapshot(project,snapshot).get("documents"))) {
            var source=graph.source(project,doc.path("id").asText());
            result.put(doc.path("id").asText(),new GraphReviewBuilder.Source(doc.path("id").asText(),(String)source.get("content_sha256"),(String)source.get("body")));
        }
        return result;
    }
    private void save(UUID job,String name,JsonNode body) { jobs.artifact(job,name,"application/json",body.toPrettyString().getBytes(StandardCharsets.UTF_8)); }
    private static ResponseStatusException stale() { return new ResponseStatusException(HttpStatus.CONFLICT,"Context changed. Reload the latest source snapshot and active review before approving."); }
}
