package dev.testweaver;

import java.util.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import org.neo4j.driver.exceptions.Neo4jException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class DocumentImportController {
    record ImportRequest(List<DocumentParser.Document> documents) {}
    record ExtractionRequest(String provider, String model) {}
    private final DocumentImportService imports;
    private final FoundationService graph;
    private final GraphReviewService reviews;
    DocumentImportController(DocumentImportService imports, FoundationService graph, GraphReviewService reviews) { this.imports = imports; this.graph = graph; this.reviews=reviews; }

    @GetMapping("/projects/{project}/context-state")
    Map<String,Object> state(@PathVariable String project) { return reviews.state(project); }
    @GetMapping("/projects/{project}/snapshots/{snapshot}/review")
    Map<String,Object> review(@PathVariable String project, @PathVariable String snapshot) throws Exception { return reviews.draft(project,snapshot); }
    @PostMapping("/projects/{project}/snapshots/{snapshot}/extract-fixture")
    Map<String,Object> extract(@PathVariable String project, @PathVariable String snapshot) throws Exception { return reviews.extractFixture(project,snapshot); }
    @PostMapping("/projects/{project}/snapshots/{snapshot}/extract")
    Map<String,Object> extractDocuments(@PathVariable String project, @PathVariable String snapshot, @RequestBody(required=false) ExtractionRequest input) throws Exception {
        return reviews.extract(project,snapshot,input==null?null:input.provider(),input==null?null:input.model());
    }
    @PostMapping("/projects/{project}/snapshots/{snapshot}/reviews")
    Map<String,Object> approve(@PathVariable String project, @PathVariable String snapshot, @RequestBody JsonNode input) throws Exception { return reviews.approve(project,snapshot,input); }
    @PostMapping("/projects/{project}/reviews/{snapshot}/retry")
    Map<String,Object> retryReview(@PathVariable String project, @PathVariable String snapshot) throws Exception { return reviews.retry(project,snapshot); }

    @PostMapping("/projects/{project}/imports")
    Map<String,Object> create(@PathVariable String project, @RequestBody ImportRequest input) throws Exception { return imports.create(project, input.documents()); }
    @GetMapping("/projects") List<Map<String,Object>> projects() { return imports.projects(); }
    @GetMapping("/imports") List<Map<String,Object>> list() throws Exception { return imports.list(); }
    @PostMapping("/projects/{project}/snapshots/{snapshot}/retry")
    Map<String,Object> retry(@PathVariable String project, @PathVariable String snapshot) { return imports.retry(project, snapshot); }
    @GetMapping("/projects/{project}/snapshots/{snapshot}/graph")
    Map<String,Object> graph(@PathVariable String project, @PathVariable String snapshot) { return graph.inspect(project, snapshot); }

    @ExceptionHandler({IllegalArgumentException.class, JsonProcessingException.class})
    ResponseEntity<?> invalid(Exception e) {
        return ResponseEntity.badRequest().body(Map.of("message", e instanceof JsonProcessingException ? "Invalid JSON document." : e.getMessage()));
    }
    @ExceptionHandler(FoundationService.MissingContext.class)
    ResponseEntity<?> missing() { return ResponseEntity.status(404).body(Map.of("message", "Snapshot not found in this project.")); }
    @ExceptionHandler({FoundationService.ContextUnavailable.class, Neo4jException.class})
    ResponseEntity<?> unavailable() { return ResponseEntity.status(503).body(Map.of("message", "Neo4j graph is unavailable. Saved documents remain available; retry projection when Neo4j is running.")); }
    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<?> storage() { return ResponseEntity.status(503).body(Map.of("message", "Document storage is unavailable.")); }
    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    ResponseEntity<?> conflict(org.springframework.web.server.ResponseStatusException e) { return ResponseEntity.status(e.getStatusCode()).body(Map.of("message",Objects.requireNonNullElse(e.getReason(),"Request failed"))); }
}
