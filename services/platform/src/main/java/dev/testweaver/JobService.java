package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class JobService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final FoundationService graph;
    private final ProjectGenerator generator;
    private final TransactionTemplate tx;
    private final ScenarioValidator validator;
    private final org.springframework.context.ApplicationEventPublisher events;
    @org.springframework.beans.factory.annotation.Value("${TESTWEAVER_BENCHMARK:false}") private boolean benchmark;
    @org.springframework.beans.factory.annotation.Value("${TESTWEAVER_REUSE_LESSONS:false}") private boolean reuseLessons;
    private static final Set<String> WORKFLOWS = Set.of("library-cycle", "vendor-timeout", "catalog-errors");
    private static final Set<String> TERMINAL = Set.of("PASSED", "FAILED", "ERROR", "CANCELLED", "TIMED_OUT");

    JobService(JdbcTemplate db, ObjectMapper json, FoundationService graph, ProjectGenerator generator, TransactionTemplate tx, ScenarioValidator validator, org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.db = db; this.json = json; this.graph = graph; this.generator = generator; this.tx = tx; this.validator=validator;
    }

    Map<String,Object> prepare(String workflow) throws Exception {
        if (workflow == null || !WORKFLOWS.contains(workflow)) throw bad("Unknown workflow");
        JsonNode feedback = feedbackContext("library", workflow);
        UUID jobId = newJob("library", "SCENARIO", null, workflow, "reference", feedback, "RUNNING");
        try {
            ObjectNode scenario = (ObjectNode) json.readTree(SeedSnapshot.resource("library/" + workflow + ".json"));
            ArrayNode context = json.createArrayNode();
            Set<String> operations = new LinkedHashSet<>();
            for (JsonNode step : scenario.path("steps")) if (step.has("operationId")) operations.add(step.path("operationId").asText());
            for (String operation : operations) context.add(json.valueToTree(graph.retrieve("library", "library-v1", operation)));
            scenario.put("retrievedContextRef", "job:" + jobId);
            UUID id = UUID.randomUUID();
            scenario.put("id", "scenario-" + id);
            String hash = scenarioHash(scenario);
            tx.executeWithoutResult(status -> {
                db.update("INSERT INTO scenario_version(id,root_id,project_id,workflow,body,content_sha256) VALUES (?,?,'library',?,?::jsonb,?)",
                        id, id, workflow, scenario.toString(), hash);
                db.update("UPDATE job SET scenario_id=? WHERE id=?", id, jobId);
                artifact(jobId, "scenario.json", "application/json", bytes(scenario.toPrettyString()));
                artifact(jobId, "graph-context.json", "application/json", bytes(context.toPrettyString()));
                artifact(jobId, "feedback-context.json", "application/json", bytes(feedback.toPrettyString()));
                finish(jobId, "PASSED", json.valueToTree(Map.of("scenarioId", id.toString(), "mode", "MANUAL_FIXTURE", "priorFeedbackCount", feedback.size())));
            });
            return Map.of("scenarioId", id, "jobId", jobId);
        } catch (Exception e) {
            fail(jobId, "Context could not be prepared. Check graph readiness and source versions.");
            throw e;
        }
    }

    Map<String,Object> scenario(UUID id) throws Exception {
        var rows = db.queryForList("SELECT id,root_id,parent_id,superseded_by,project_id,workflow,version,body::text,content_sha256,approved_at FROM scenario_version WHERE id=?", id);
        if (rows.isEmpty()) throw missing();
        var row = new LinkedHashMap<>(rows.getFirst());
        row.put("body", json.readTree((String) row.get("body")));
        return row;
    }

    void approve(UUID id, String expectedHash) throws Exception {
        var row = scenario(id);
        current(row);
        if (!Objects.equals(row.get("content_sha256"), expectedHash)) throw conflict("Scenario changed; reload before approval");
        ObjectNode body = ((ObjectNode) row.get("body")).deepCopy();
        if (!scenarioHash(body).equals(expectedHash)) throw conflict("Scenario content hash mismatch");
        for (JsonNode question : body.path("unresolvedQuestions")) if (question.path("required").asBoolean()) throw conflict("Required questions are unresolved");
        ObjectNode approval = body.putObject("approval");
        approval.put("status", "APPROVED").put("scenarioVersion", body.path("version").asInt())
                .put("contextSnapshotId", body.path("contextSnapshotId").asText()).put("mappingVersion", ApiContract.uploaded(body) ? "uploaded-mappings-v1" : "library-mappings-v1")
                .put("reviewer", "local-user").put("approvedAt", Instant.now().toString()).put("contentSha256", expectedHash);
        validator.validate(body);
        verifySources(body);
        generator.files(body,json.createArrayNode(), context(body));
        tx.executeWithoutResult(status -> {
            db.queryForList("SELECT id FROM scenario_version WHERE id=? FOR UPDATE",id);
            if (db.queryForObject("SELECT superseded_by FROM scenario_version WHERE id=?",UUID.class,id)!=null) throw conflict("A newer scenario version exists.");
            graph.requireCurrent(body.path("projectId").asText(),body.path("contextSnapshotId").asText());
            db.update("UPDATE scenario_version SET body=?::jsonb,approved_at=COALESCE(approved_at,now()) WHERE id=? AND content_sha256=?", body.toString(), id, expectedHash);
        });
    }

    Map<String,Object> edit(UUID id, String expectedHash, JsonNode input) throws Exception {
        var old=scenario(id);
        current(old);
        if (!Objects.equals(expectedHash,old.get("content_sha256"))) throw conflict("Scenario changed; reload before editing.");
        if (!input.isObject()) throw bad("Scenario must be a JSON object.");
        ObjectNode body=input.deepCopy();
        JsonNode prior=(JsonNode)old.get("body");
        for (String field : List.of("projectId","contextSnapshotId","graphSnapshotId","generationMode","environmentRef","credentialRefs","fixtures","cleanupRefs"))
            if (!body.path(field).equals(prior.path(field))) throw bad("Editing cannot change "+field+"; prepare a new scenario for a different context or environment.");
        UUID next=UUID.randomUUID();
        body.put("id","scenario-"+next).put("version",((Number)old.get("version")).intValue()+1);
        body.putObject("approval").put("status","DRAFT");
        ArrayNode context=context(body);
        ContextGrounding.validate(body,context);
        if (ApiContract.uploaded(body)) ApiContract.validate(body, context, json);
        UUID job=UUID.randomUUID();
        body.put("retrievedContextRef","job:"+job);
        validator.validate(body); verifySources(body);
        String hash=scenarioHash(body), project=(String)old.get("project_id"), workflow=(String)old.get("workflow");
        JsonNode feedback=feedbackContext(project,workflow);
        return tx.execute(status -> {
            var locked=db.queryForList("SELECT superseded_by FROM scenario_version WHERE id=? FOR UPDATE",id).getFirst();
            if (locked.get("superseded_by")!=null) throw conflict("A newer scenario version exists; reload it before editing.");
            graph.requireCurrent(project,body.path("contextSnapshotId").asText());
            db.update("INSERT INTO scenario_version(id,root_id,parent_id,project_id,workflow,version,body,content_sha256) VALUES (?,?,?,?,?,?,?::jsonb,?)",
                    next,old.get("root_id"),id,project,workflow,body.path("version").asInt(),body.toString(),hash);
            db.update("UPDATE scenario_version SET superseded_by=? WHERE id=?",next,id);
            db.update("INSERT INTO job(id,project_id,scenario_id,workflow,kind,status,feedback_context) VALUES (?,?,?,?,'SCENARIO','RUNNING',?::jsonb)",job,project,next,workflow,feedback.toString());
            artifact(job,"scenario.json","application/json",bytes(body.toPrettyString()));
            artifact(job,"graph-context.json","application/json",bytes(context.toPrettyString()));
            artifact(job,"feedback-context.json","application/json",bytes(feedback.toPrettyString()));
            finish(job,"PASSED",json.valueToTree(Map.of("scenarioId",next,"parentId",id,"approval","DRAFT","mode","HUMAN_EDIT")));
            return Map.<String,Object>of("scenarioId",next,"jobId",job);
        });
    }

    ArrayNode context(JsonNode body) throws Exception {
        String project=body.path("projectId").asText(), snapshot=body.path("contextSnapshotId").asText();
        graph.requireCurrent(project,snapshot);
        ArrayNode context=json.createArrayNode();
        Set<String> operations=new LinkedHashSet<>();
        for (JsonNode step : body.path("steps")) if (step.has("operationId")) operations.add(step.path("operationId").asText());
        for (String operation : operations) context.add(json.valueToTree(graph.retrieve(project,snapshot,operation)));
        return context;
    }

    Map<String,Object> savePlan(UUID job, String project, String snapshot, String workflow, JsonNode proposed, JsonNode context, JsonNode metadata) throws Exception {
        if (!proposed.isObject()) throw bad("Provider output must be a scenario object.");
        ObjectNode body=proposed.deepCopy();
        UUID id=UUID.randomUUID();
        body.put("id","scenario-"+id).put("version",1).put("projectId",project).put("contextSnapshotId",snapshot).put("graphSnapshotId",snapshot)
                .put("generationMode","CONTEXT_ENRICHED").put("retrievedContextRef","job:"+job).put("environmentRef",workflow.equals("api-contract") ? "uploaded-api" : "demo-library");
        body.putArray("credentialRefs"); body.putArray("fixtures"); body.putArray("cleanupRefs");
        if (!ApiContract.uploaded(body)) {
            ((ArrayNode)body.path("credentialRefs")).add("assertion-db"); ((ArrayNode)body.path("fixtures")).add("isolated-library-run");
            ((ArrayNode)body.path("cleanupRefs")).add("delete-run-data");
        }
        body.putObject("approval").put("status","DRAFT");
        validator.validate(body); verifySources(body);
        ContextGrounding.validate(body,context);
        if (ApiContract.uploaded(body)) ApiContract.validate(body, context, json);
        String hash=scenarioHash(body);
        return tx.execute(status -> {
            graph.requireCurrent(project,snapshot);
            db.update("INSERT INTO scenario_version(id,root_id,project_id,workflow,body,content_sha256) VALUES (?,?,?,?,?::jsonb,?)",id,id,project,workflow,body.toString(),hash);
            db.update("UPDATE job SET scenario_id=? WHERE id=?",id,job);
            artifact(job,"scenario.json","application/json",bytes(body.toPrettyString()));
            finish(job,"PASSED",json.valueToTree(Map.of("scenarioId",id,"provider",metadata.path("provider").asText(),"mode","CONTEXT_ENRICHED","approval","DRAFT")));
            return Map.<String,Object>of("scenarioId",id,"jobId",job);
        });
    }

    private void current(Map<String,Object> row) {
        if (row.get("superseded_by")!=null) throw conflict("A newer scenario version exists. Its approval is required before running.");
        JsonNode body=(JsonNode)row.get("body");
        graph.requireCurrent(body.path("projectId").asText(),body.path("contextSnapshotId").asText());
    }

    void verifySources(JsonNode body) throws Exception {
        String project=body.path("projectId").asText(), snapshot=body.path("contextSnapshotId").asText();
        String canonical=db.queryForObject("SELECT canonical_json::text FROM context_snapshot WHERE project_id=? AND id=?",String.class,project,snapshot);
        Set<String> documents=new HashSet<>();
        for (JsonNode node : json.readTree(canonical).path("nodes")) if (node.path("kind").asText().equals("SourceDocumentVersion")) documents.add(node.path("id").asText());
        for (JsonNode ref : body.path("sourceRefs")) {
            String id=ref.path("documentVersionId").asText();
            if (!documents.contains(id)) throw bad("Source is not part of the selected context snapshot.");
            var source=graph.source(project,id);
            if (!ref.path("contentSha256").asText().equals(source.get("content_sha256"))) throw bad("Source hash does not match the immutable document.");
            JsonNode locator=ref.path("locator");
            if (locator.has("lineEnd") && locator.path("lineEnd").asInt()>((String)source.get("body")).split("\n",-1).length) throw bad("Source line does not exist.");
            if (locator.has("jsonPointer") && ApiContract.read((String)source.get("body")).at(locator.path("jsonPointer").asText()).isMissingNode()) throw bad("Source JSON pointer does not exist.");
        }
    }

    Map<String,Object> generate(UUID id) throws Exception {
        var row = approved(id);
        String workflow = (String) row.get("workflow");
        JsonNode feedback = feedbackContext((String)row.get("project_id"),workflow);
        UUID jobId = newJob((String)row.get("project_id"),"GENERATION", id, workflow, "reference", feedback, "RUNNING");
        try {
            var files = projectFiles(row, feedback);
            byte[] zip = generator.zip(files);
            tx.executeWithoutResult(status -> {
                artifact(jobId, "tests.zip", "application/zip", zip);
                artifact(jobId, "scenario.json", "application/json", bytes(files.get(ProjectGenerator.SCENARIO)));
                artifact(jobId, "feedback-context.json", "application/json", bytes(feedback.toPrettyString()));
                finish(jobId, "PASSED", json.valueToTree(Map.of("fileCount", files.size(), "priorFeedbackCount", feedback.size(), "generatorVersion", ApiContract.uploaded((JsonNode)row.get("body")) ? ApiProjectGenerator.VERSION : ProjectGenerator.VERSION)));
            });
            return Map.of("jobId", jobId);
        } catch (Exception e) { fail(jobId, "Project generation failed"); throw e; }
    }

    Map<String,Object> queue(UUID id, String target) throws Exception {
        if (ApiContract.uploaded((JsonNode)scenario(id).get("body"))) throw bad("Download this project and configure its target locally. The hosted worker currently runs the library demo.");
        if (target == null || !Set.of("reference", "missing-stock-update").contains(target)) throw bad("Unknown test target");
        var row = approved(id);
        JsonNode feedback = feedbackContext((String)row.get("project_id"),(String) row.get("workflow"));
        byte[] project = generator.zip(projectFiles(row, feedback));
        return tx.execute(status -> {
            UUID jobId = newJob((String)row.get("project_id"),"EXECUTION", id, (String) row.get("workflow"), target, feedback, "QUEUED");
            artifact(jobId, "tests.zip", "application/zip", project);
            artifact(jobId, "scenario.json", "application/json", bytes(((JsonNode) row.get("body")).toPrettyString()));
            artifact(jobId, "feedback-context.json", "application/json", bytes(feedback.toPrettyString()));
            return Map.of("jobId", jobId);
        });
    }

    private Map<String,Object> approved(UUID id) throws Exception {
        var row = scenario(id);
        current(row);
        JsonNode body = (JsonNode) row.get("body");
        validator.validate(body);
        if (row.get("approved_at") == null || !body.path("approval").path("status").asText().equals("APPROVED")
                || !scenarioHash(body).equals(body.path("approval").path("contentSha256").asText()))
            throw conflict("Approve this scenario version first");
        return row;
    }

    List<Map<String,Object>> jobs(int offset, Instant createdBefore, int limit, String search, String kind, String status, boolean flagged) {
        if (offset < 0 || offset > 1000000) throw bad("Job offset must be between 0 and 1000000.");
        if (limit < 1 || limit > 100) throw bad("Job limit must be between 1 and 100.");
        return db.queryForList("""
                SELECT j.id,j.project_id,j.scenario_id,j.workflow,j.kind,j.status,j.target,j.finished_at,
                       to_char(j.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"') AS created_at,
                       count(*) OVER () AS total,
                       COALESCE(jsonb_array_length(a.score->'questions')>0, false) AS flagged,
                       (SELECT rating FROM job_feedback f WHERE f.job_id=j.id ORDER BY f.created_at DESC LIMIT 1) AS rating
                FROM job j LEFT JOIN job_assessment a ON a.job_id=j.id
                WHERE (NOT ? OR jsonb_array_length(a.score->'questions')>0) AND j.created_at <= ? AND (? = '' OR j.kind = ?) AND (? = '' OR j.status = ?)
                  AND (? = '' OR strpos(lower(concat_ws(' ', j.project_id, j.workflow, j.id, j.target)), lower(?)) > 0)
                ORDER BY j.created_at DESC, j.id DESC LIMIT ? OFFSET ?
                """, flagged, java.sql.Timestamp.from(createdBefore), kind, kind, status, status, search, search, limit, offset);
    }

    Map<String,Object> job(UUID id) throws Exception {
        var rows = db.queryForList("SELECT id,project_id,scenario_id,workflow,kind,status,target,created_at,finished_at,result::text,feedback_context::text FROM job WHERE id=?", id);
        if (rows.isEmpty()) throw missing();
        var row = new LinkedHashMap<>(rows.getFirst());
        row.put("result", json.readTree((String) row.get("result")));
        row.put("feedback_context", json.readTree((String) row.get("feedback_context")));
        row.put("artifacts", db.queryForList("SELECT id,name,media_type,sha256,octet_length(content) AS size FROM artifact WHERE job_id=? ORDER BY name", id));
        row.put("feedback", db.queryForList("SELECT rating,worked,failed,suggestion,reusable,created_at FROM job_feedback WHERE job_id=? ORDER BY created_at DESC LIMIT 20", id));
        return row;
    }

    Map<String,Object> artifact(UUID id) {
        var rows = db.queryForList("SELECT a.name,a.media_type,a.content FROM artifact a JOIN job j ON j.id=a.job_id WHERE a.id=?", id);
        if (rows.isEmpty()) throw missing();
        return rows.getFirst();
    }

    JsonNode jobArtifact(UUID job, String name) throws Exception {
        var rows = db.queryForList("SELECT content FROM artifact WHERE job_id=? AND name=?", job, name);
        if (rows.isEmpty()) throw bad("This job has no " + name + " artifact to review.");
        return json.readTree((byte[]) rows.getFirst().get("content"));
    }

    void feedback(UUID id, JsonNode input) throws Exception {
        if (!TERMINAL.contains(job(id).get("status"))) throw conflict("Rate a completed job");
        if (!input.path("rating").isIntegralNumber() || input.path("rating").asInt() < 1 || input.path("rating").asInt() > 5
                || !input.path("reusable").isBoolean()) throw bad("Rating must be 1–5; reusable must be true or false");
        for (String field : List.of("worked", "failed", "suggestion"))
            if (!input.path(field).isTextual() || input.path(field).asText().length() > 2000) throw bad("Feedback fields are limited to 2000 characters");
        db.update("INSERT INTO job_feedback(id,job_id,rating,worked,failed,suggestion,reusable) VALUES (?,?,?,?,?,?,?)",
                UUID.randomUUID(), id, input.path("rating").asInt(), input.path("worked").asText(), input.path("failed").asText(),
                input.path("suggestion").asText(), input.path("reusable").asBoolean());
    }

    void addVerifiedLessons(UUID job, String project, String snapshot, String workflow, List<String> operations, ArrayNode feedback) {
        if (benchmark || !reuseLessons) return;
        var lessons = db.queryForList("""
                SELECT j.id AS job_id, a.score->'lesson'->>'operation' AS operation,
                       a.score->'lesson'->>'source' AS source, a.score->'lesson'->>'suggestion' AS suggestion
                FROM job_assessment a JOIN job j ON j.id=a.job_id
                WHERE j.project_id=? AND j.workflow=? AND a.score->'lesson'->>'snapshot'=?
                ORDER BY j.created_at DESC LIMIT 50
                """, project,workflow,snapshot);
        ArrayNode selected = json.createArrayNode();
        Set<String> seen = new HashSet<>();
        for (var lesson : lessons) {
            if (!operations.contains(lesson.get("operation")) || !seen.add((String)lesson.get("suggestion"))) continue;
            ObjectNode entry = json.valueToTree(lesson);
            selected.add(entry.put("origin","contract-validator").put("snapshot",snapshot));
            if (selected.size()==3) break;
        }
        if (!selected.isEmpty()) {
            feedback.addAll(selected);
            artifact(job,"verified-lessons.json","application/json",bytes(selected.toPrettyString()));
        }
    }

    JsonNode feedbackContext(String project, String workflow) {
        if (benchmark) return json.createArrayNode();
        return json.valueToTree(db.queryForList("SELECT * FROM (SELECT DISTINCT ON (f.job_id) f.job_id,f.rating,f.worked,f.failed,f.suggestion,f.reusable,f.created_at,j.kind,j.status "
                + "FROM job_feedback f JOIN job j ON j.id=f.job_id WHERE j.project_id=? AND j.workflow=? "
                + "ORDER BY f.job_id,f.created_at DESC) latest WHERE reusable=true ORDER BY created_at DESC LIMIT 10", project, workflow));
    }

    UUID contextJob(String kind, String project, String workflow) {
        UUID id = UUID.randomUUID();
        JsonNode feedback = feedbackContext(project, workflow);
        db.update("INSERT INTO job(id,project_id,workflow,kind,status,target,feedback_context,lease_until) VALUES (?,?,?,?,'RUNNING','context',?::jsonb,now()+interval '5 minutes')",
                id, project, workflow, kind, feedback.toString());
        artifact(id, "feedback-context.json", "application/json", bytes(feedback.toPrettyString()));
        return id;
    }

    Map<String,Object> claim() {
        return tx.execute(status -> {
            db.queryForList("SELECT pg_advisory_xact_lock(31874061)");
            var expired = db.queryForList("SELECT id FROM job WHERE kind<>'EXECUTION' AND status='RUNNING' AND lease_until<now() FOR UPDATE");
            for (var row : expired) {
                UUID id = (UUID) row.get("id");
                JsonNode result = json.valueToTree(Map.of("status", "TIMED_OUT", "message", "Worker lease expired; inspect the runner before retrying"));
                artifact(id, "error.json", "application/json", bytes(result.toPrettyString()));
                finish(id, "TIMED_OUT", result);
            }
            var interrupted = db.queryForList("SELECT id,target,cancel_requested FROM job WHERE kind='EXECUTION' AND status='RUNNING' AND lease_until<now() ORDER BY created_at LIMIT 1 FOR UPDATE");
            if (!interrupted.isEmpty()) {
                var recovery = new LinkedHashMap<>(interrupted.getFirst());
                UUID lease = UUID.randomUUID();
                db.update("UPDATE job SET lease_token=?,lease_until=now()+interval '5 minutes' WHERE id=?",lease,recovery.get("id"));
                recovery.put("leaseToken",lease);
                recovery.put("cleanupOnly",Boolean.TRUE.equals(recovery.remove("cancel_requested")) ? "CANCELLED" : "TIMED_OUT");
                return recovery;
            }
            var rows = db.queryForList("SELECT id,scenario_id,target FROM job WHERE kind='EXECUTION' AND status='QUEUED' "
                    + "AND NOT EXISTS (SELECT 1 FROM job WHERE kind='EXECUTION' AND status='RUNNING') ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED");
            if (rows.isEmpty()) return Map.of();
            var row = new LinkedHashMap<>(rows.getFirst());
            UUID lease = UUID.randomUUID();
            db.update("UPDATE job SET status='RUNNING',lease_token=?,lease_until=now()+interval '5 minutes' WHERE id=?", lease, row.get("id"));
            try {
                approved((UUID) row.get("scenario_id"));
                byte[] project = db.queryForObject("SELECT content FROM artifact WHERE job_id=? AND name='tests.zip'", byte[].class, row.get("id"));
                row.put("files", generator.unzip(project));
                row.put("leaseToken", lease);
                return row;
            } catch (Exception e) {
                fail((UUID) row.get("id"), "Approved execution inputs could not be loaded");
                return Map.of();
            }
        });
    }

    void cancel(UUID id) {
        tx.executeWithoutResult(status -> {
            var rows=db.queryForList("SELECT kind,status FROM job WHERE id=? FOR UPDATE",id);
            if (rows.isEmpty()) throw missing();
            var row=rows.getFirst();
            if (!"EXECUTION".equals(row.get("kind"))) throw bad("Only execution jobs can be cancelled.");
            if (TERMINAL.contains(row.get("status"))) return;
            db.update("UPDATE job SET cancel_requested=true WHERE id=?",id);
            if ("QUEUED".equals(row.get("status"))) {
                var result=json.createObjectNode().put("status","CANCELLED").put("message","Cancelled before execution.");
                artifact(id,"results.json","application/json",bytes(result.toPrettyString()));
                finish(id,"CANCELLED",result);
            }
        });
    }

    Map<String,Object> control(UUID id, UUID lease) {
        var rows=db.queryForList("SELECT cancel_requested FROM job WHERE id=? AND status='RUNNING' AND lease_token=? AND lease_until>now()",id,lease);
        if (rows.isEmpty()) throw conflict("Execution lease is no longer active");
        return Map.of("cancelRequested",rows.getFirst().get("cancel_requested"));
    }

    JsonNode publicReport(UUID id) throws Exception {
        var job=job(id);
        if (!"EXECUTION".equals(job.get("kind")) || !TERMINAL.contains(job.get("status"))) throw conflict("Choose a completed execution.");
        ObjectNode output=json.createObjectNode();
        for (String field : List.of("id","scenario_id","workflow","status","target","created_at","finished_at")) output.set(field,json.valueToTree(job.get(field)));
        JsonNode result=(JsonNode)job.get("result");
        for (String field : List.of("generatorVersion","runnerImage","vendorMode","inputHashes")) if (result.has(field)) output.set(field,result.get(field));
        // Omit bodies, assertion values, logs and free-text errors from the shareable summary.
        if (result.has("cleanup")) output.putObject("cleanup").put("status",result.path("cleanup").path("status").asText());
        var steps=output.putArray("steps");
        for (JsonNode step : result.path("steps")) {
            var safe=steps.addObject();
            for (String field : List.of("id","type","status","durationMs","operationId","queryId","sourceRefs","expectedStatus","actualStatus","attempts"))
                if (step.has(field)) safe.set(field,step.get(field));
        }
        return output;
    }

    void complete(UUID id, UUID lease, JsonNode report, String log) {
        String outcome = report.path("status").asText();
        if (!report.isObject() || !TERMINAL.contains(outcome) || report.toString().length() > 1000000 || log.length() > 100000) throw bad("Invalid or oversized worker report");
        tx.executeWithoutResult(status -> {
            var rows = db.queryForList("SELECT id,cancel_requested FROM job WHERE id=? AND status='RUNNING' AND lease_token=? AND lease_until>now() FOR UPDATE", id, lease);
            if (rows.isEmpty()) throw conflict("Execution lease is no longer active");
            ObjectNode result = report.deepCopy();
            if (Boolean.TRUE.equals(rows.getFirst().get("cancel_requested")) && result.path("cleanup").path("status").asText().equals("PASSED")) {
                result.put("testOutcome",outcome).put("status","CANCELLED");
            }
            artifact(id, "results.json", "application/json", bytes(result.toPrettyString()));
            artifact(id, "runner.log", "text/plain", bytes(log));
            finish(id, result.path("status").asText(), result);
        });
    }

    private UUID newJob(String project, String kind, UUID scenario, String workflow, String target, JsonNode feedback, String status) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO job(id,project_id,scenario_id,workflow,kind,status,target,feedback_context,lease_until) VALUES (?,?,?,?,?,?,?,?::jsonb,now()+interval '5 minutes')",
                id, project, scenario, workflow, kind, status, target, feedback.toString());
        return id;
    }

    private Map<String,String> projectFiles(Map<String,Object> scenario, JsonNode feedback) throws Exception {
        var files = generator.files((JsonNode) scenario.get("body"), feedback, context((JsonNode) scenario.get("body")));
        byte[] context = db.queryForObject("SELECT a.content FROM artifact a JOIN job j ON a.job_id=j.id WHERE j.scenario_id=? AND j.kind='SCENARIO' AND a.name='graph-context.json' ORDER BY j.created_at LIMIT 1", byte[].class, scenario.get("id"));
        if (context == null) throw conflict("Missing graph evidence for this scenario");
        files.put(ProjectGenerator.GRAPH, new String(context, StandardCharsets.UTF_8));
        return files;
    }

    void fail(UUID id, String message) {
        JsonNode result = json.valueToTree(Map.of("status", "ERROR", "message", message));
        tx.executeWithoutResult(status -> {
            artifact(id, "error.json", "application/json", bytes(result.toPrettyString()));
            finish(id, "ERROR", result);
        });
    }

    void finish(UUID id, String status, JsonNode result) {
        String kind = db.queryForObject("UPDATE job SET status=?,result=?::jsonb,finished_at=now(),lease_until=null WHERE id=? RETURNING kind",
                String.class, status, result.toString(), id);
        if ("SCENARIO".equals(kind) || "EXTRACTION".equals(kind))
            events.publishEvent(new JobAssessment.Finished(id));
    }

    void artifact(UUID job, String name, String media, byte[] content) {
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
            db.update("INSERT INTO artifact(id,job_id,name,media_type,sha256,content) VALUES (?,?,?,?,?,?)", UUID.randomUUID(), job, name, media, hash, content);
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static String scenarioHash(JsonNode node) throws Exception {
        ObjectNode copy = ((ObjectNode) node).deepCopy();
        copy.remove("approval");
        return SeedSnapshot.sha256(sorted(copy).toString());
    }
    private static JsonNode sorted(JsonNode node) {
        if (node.isObject()) {
            var result = JsonNodeFactory.instance.objectNode();
            var keys = new TreeSet<String>(); node.fieldNames().forEachRemaining(keys::add);
            for (String key : keys) result.set(key, sorted(node.get(key)));
            return result;
        }
        if (node.isArray()) {
            var result = JsonNodeFactory.instance.arrayNode(); node.forEach(value -> result.add(sorted(value))); return result;
        }
        return node;
    }
    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
    private static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND, "Job or scenario not found"); }
}


