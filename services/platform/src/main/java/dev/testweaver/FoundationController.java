package dev.testweaver;

import java.util.*;
import org.neo4j.driver.exceptions.Neo4jException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class FoundationController {
    private final FoundationService foundation;
    FoundationController(FoundationService foundation) { this.foundation = foundation; }

    @GetMapping("/foundation")
    Map<String,Object> foundation() {
        return Map.of("milestone", 0, "mode", "MANUAL_FIXTURE", "snapshots", foundation.snapshots(), "runStates", RunState.values());
    }

    @GetMapping("/projects/{projectId}/snapshots/{snapshotId}/context/{operationId}")
    Map<String,Object> context(@PathVariable String projectId, @PathVariable String snapshotId, @PathVariable String operationId) throws Exception {
        return foundation.retrieve(projectId, snapshotId, operationId);
    }

    @GetMapping("/projects/{projectId}/documents/{documentId}")
    Map<String,Object> source(@PathVariable String projectId, @PathVariable String documentId) {
        return foundation.source(projectId, documentId);
    }

    @ExceptionHandler(FoundationService.MissingContext.class)
    ResponseEntity<?> missing() { return error(404, "CONTEXT_NOT_FOUND", "No approved operation, document or snapshot exists in this project scope."); }

    @ExceptionHandler({FoundationService.ContextUnavailable.class, Neo4jException.class})
    ResponseEntity<?> unavailable() { return error(503, "GRAPH_UNAVAILABLE", "Context retrieval requires a READY Neo4j projection. Check Neo4j connectivity; restart platform to retry a failed import."); }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<?> storageUnavailable() { return error(503, "STORAGE_UNAVAILABLE", "Platform PostgreSQL is unavailable; context evidence could not be read or recorded."); }

    @ExceptionHandler(FoundationService.ContextLimit.class)
    ResponseEntity<?> limit() { return error(422, "CONTEXT_LIMIT", "Context exceeds the 100-path or 7-level usable dependency bound; narrow the snapshot before planning."); }

    @ExceptionHandler(FoundationService.ContextCycle.class)
    ResponseEntity<?> cycle() { return error(422, "DEPENDENCY_CYCLE", "The approved dependency graph contains a cycle; resolve it before planning."); }

    private ResponseEntity<?> error(int status, String code, String message) {
        return ResponseEntity.status(status).body(Map.of("code", code, "message", message));
    }
}
