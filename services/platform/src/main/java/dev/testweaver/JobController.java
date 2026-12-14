package dev.testweaver;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class JobController {
    record Prepare(String workflow) {}
    record Approve(String contentHash) {}
    record Edit(String contentHash, JsonNode body) {}
    record Plan(String snapshotId, String workflow, String provider, String model, String objective, List<String> operations) {}
    record ReviewOutput(JsonNode body, String reviewer, String notes) {}
    record Run(String target) {}
    record Completion(UUID leaseToken, JsonNode report, String log) {}
    record Control(UUID leaseToken) {}
    private final JobService jobs;
    private final JobAssessment assessments;
    private final ScenarioPlanningService planning;
    private final byte[] workerToken;

    JobController(JobService jobs, ScenarioPlanningService planning, JobAssessment assessments, @Value("${WORKER_TOKEN}") String token) {
        this.jobs = jobs;
        this.assessments = assessments;
        this.planning=planning;
        if (token.length() < 16) throw new IllegalArgumentException("Worker token must have at least 16 characters");
        this.workerToken = token.getBytes(StandardCharsets.UTF_8);
    }
    @PostMapping("/library/scenarios") Map<String,Object> prepare(@RequestBody Prepare input) throws Exception { return jobs.prepare(input.workflow()); }
    @GetMapping("/providers") List<Map<String,Object>> providers() { return planning.providers(); }
    @GetMapping("/providers/openrouter/models") Map<String,Object> models() {
        try { return planning.models(); }
        catch (Exception e) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"OpenRouter model catalog is unavailable. Try again later."); }
    }
    @PostMapping("/projects/{project}/plans") Map<String,Object> plan(@PathVariable String project, @RequestBody Plan input) throws Exception {
        if (input.snapshotId()==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Reviewed snapshot ID is required");
        return planning.plan(project,input.snapshotId(),input.workflow(),input.provider(),input.model(),input.objective()==null?input.workflow():input.objective(),input.operations());
    }
    @GetMapping("/scenarios/{id}") Map<String,Object> scenario(@PathVariable UUID id) throws Exception { return jobs.scenario(id); }
    @PostMapping("/scenarios/{id}/approve") void approve(@PathVariable UUID id, @RequestBody Approve input) throws Exception { jobs.approve(id, input.contentHash()); }
    @PostMapping("/scenarios/{id}/revisions") Map<String,Object> edit(@PathVariable UUID id, @RequestBody Edit input) throws Exception {
        if (input.body()==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Scenario body is required");
        return jobs.edit(id,input.contentHash(),input.body());
    }
    @PostMapping("/scenarios/{id}/generate") Map<String,Object> generate(@PathVariable UUID id) throws Exception { return jobs.generate(id); }
    @PostMapping("/scenarios/{id}/runs") Map<String,Object> run(@PathVariable UUID id, @RequestBody Run input) throws Exception { return jobs.queue(id, input.target()); }
    @GetMapping("/jobs") List<Map<String,Object>> jobs(@RequestParam(defaultValue="0") int offset,
            @RequestParam(required=false) java.time.Instant createdBefore,
            @RequestParam(defaultValue="100") int limit, @RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="") String kind, @RequestParam(defaultValue="") String status,
            @RequestParam(defaultValue="false") boolean flagged) {
        return jobs.jobs(offset, createdBefore == null ? java.time.Instant.now() : createdBefore,
                limit, search.strip(), kind, status, flagged);
    }
    @GetMapping("/jobs/{id}") Map<String,Object> job(@PathVariable UUID id) throws Exception {
        var job = jobs.job(id);
        if (!Set.of("RUNNING","QUEUED").contains(job.get("status"))) job.put("assessment", assessments.detail(id));
        return job;
    }
    @GetMapping("/jobs/{id}/review-preview")
    Map<String,Object> preview(@PathVariable UUID id) throws Exception {
        return assessments.preview(id);
    }
    record Critique(String provider, String model, String hash) {}
    @PostMapping("/jobs/{id}/critique")
    Map<String,Object> critique(@PathVariable UUID id, @RequestBody Critique input) throws Exception {
        assessments.review(id,input.provider(),input.model(),input.hash());
        return job(id);
    }
    @PostMapping("/jobs/{id}/review-output") Map<String,Object> reviewOutput(@PathVariable UUID id, @RequestBody ReviewOutput input) throws Exception {
        return planning.reviewFailed(id, input.body(), input.reviewer(), input.notes());
    }
    @PostMapping("/jobs/{id}/cancel") void cancel(@PathVariable UUID id) { jobs.cancel(id); }
    @GetMapping("/jobs/{id}/report") ResponseEntity<byte[]> report(@PathVariable UUID id) throws Exception {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=execution-summary.json")
                .body(jobs.publicReport(id).toPrettyString().getBytes(StandardCharsets.UTF_8));
    }
    @PostMapping("/worker/jobs/{id}/control") Map<String,Object> control(@RequestHeader("X-Worker-Token") String token,
            @PathVariable UUID id, @RequestBody Control input) {
        authorize(token);
        if (input.leaseToken()==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Lease token is required");
        return jobs.control(id,input.leaseToken());
    }
    @PostMapping("/jobs/{id}/feedback") void feedback(@PathVariable UUID id, @RequestBody JsonNode body) throws Exception { jobs.feedback(id, body); }
    @GetMapping("/artifacts/{id}") ResponseEntity<byte[]> artifact(@PathVariable UUID id) {
        var artifact = jobs.artifact(id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String) artifact.get("media_type")))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename((String) artifact.get("name")).build().toString())
                .body((byte[]) artifact.get("content"));
    }
    @PostMapping("/worker/claim") Map<String,Object> claim(@RequestHeader("X-Worker-Token") String token) { authorize(token); return jobs.claim(); }
    @PostMapping("/worker/jobs/{id}/complete") void complete(@RequestHeader("X-Worker-Token") String token,
                                                          @PathVariable UUID id, @RequestBody Completion input) {
        authorize(token);
        if (input.leaseToken() == null || input.report() == null || input.log() == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Incomplete report");
        jobs.complete(id, input.leaseToken(), input.report(), input.log());
    }
    private void authorize(String token) {
        if (!MessageDigest.isEqual(workerToken, token.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid worker token");
    }
    @ExceptionHandler(ResponseStatusException.class) ResponseEntity<?> invalid(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", Objects.requireNonNullElse(e.getReason(), "Request failed")));
    }
    @ExceptionHandler(IllegalArgumentException.class) ResponseEntity<?> validation(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("message",Objects.requireNonNullElse(e.getMessage(),"Invalid scenario")));
    }
    @ExceptionHandler({FoundationService.ContextUnavailable.class, org.neo4j.driver.exceptions.Neo4jException.class})
    ResponseEntity<?> graphUnavailable() { return ResponseEntity.status(503).body(Map.of("message", "Neo4j context is unavailable. Check graph readiness.")); }
}
