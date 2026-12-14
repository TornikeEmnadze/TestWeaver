package dev.testweaver;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class DocumentImportService {
    @org.springframework.beans.factory.annotation.Value("${TESTWEAVER_BENCHMARK:false}") private boolean benchmark;
    private final DocumentParser parser;
    private final ObjectMapper json;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final FoundationService graph;
    private final JobService jobs;

    DocumentImportService(DocumentParser parser, ObjectMapper json, JdbcTemplate db, TransactionTemplate tx, FoundationService graph, JobService jobs) {
        this.parser = parser; this.json = json; this.db = db; this.tx = tx; this.graph = graph; this.jobs = jobs;
    }

    Map<String,Object> create(String project, List<DocumentParser.Document> documents) throws Exception {
        var parsed = parser.parse(project, documents);
        var snapshot = parsed.snapshot();
        UUID job = UUID.randomUUID();
        String metadata = json.writeValueAsString(parsed.documents().stream().map(source -> Map.of(
                "id", source.id(), "name", source.name(), "kind", source.kind(), "sha256", source.sha256())).toList());
        String warnings = json.writeValueAsString(parsed.warnings());
        String sources = json.writeValueAsString(parsed.documents());
        if (sources.getBytes(StandardCharsets.UTF_8).length > 5_000_000) throw new IllegalArgumentException("Encoded source bundle exceeds the 5 MB artifact limit.");
        tx.executeWithoutResult(status -> {
            db.update("INSERT INTO project(id,name) VALUES (?,?) ON CONFLICT DO NOTHING", project, project);
            for (var source : parsed.documents()) {
                db.update("INSERT INTO source_document_version(project_id,id,content_sha256,body) VALUES (?,?,?,?) ON CONFLICT DO NOTHING",
                        project, source.id(), source.sha256(), source.body());
            }
            db.update("INSERT INTO context_snapshot(project_id,id,content_sha256,canonical_json) VALUES (?,?,?,?::jsonb)",
                    project, snapshot.snapshotId(), snapshot.hash(), snapshot.json());
            db.update("INSERT INTO project_context_state(project_id,source_snapshot_id) VALUES (?,?) ON CONFLICT(project_id) "
                    + "DO UPDATE SET source_snapshot_id=excluded.source_snapshot_id,active_snapshot_id=null", project, snapshot.snapshotId());
            begin(job, project);
            db.update("INSERT INTO document_import(project_id,snapshot_id,job_id,documents,warnings) VALUES (?,?,?,?::jsonb,?::jsonb)",
                    project, snapshot.snapshotId(), job, metadata, warnings);
            save(job, "sources.json", sources);
            save(job, "context-snapshot.json", snapshot.json());
            save(job, "import-warnings.json", warnings);
        });
        return project(project, snapshot.snapshotId(), job);
    }

    Map<String,Object> retry(String project, String snapshot) {
        var rows = db.queryForList("SELECT s.canonical_json::text,i.warnings::text FROM document_import i JOIN context_snapshot s "
                + "ON s.project_id=i.project_id AND s.id=i.snapshot_id WHERE i.project_id=? AND i.snapshot_id=?", project, snapshot);
        if (rows.isEmpty()) throw new FoundationService.MissingContext();
        UUID job = UUID.randomUUID();
        tx.executeWithoutResult(status -> {
            begin(job, project);
            save(job, "context-snapshot.json", (String) rows.getFirst().get("canonical_json"));
            save(job, "import-warnings.json", (String) rows.getFirst().get("warnings"));
        });
        return project(project, snapshot, job);
    }

    private Map<String,Object> project(String project, String snapshot, UUID job) {
        try {
            graph.projectStored(project, snapshot);
            var result = Map.<String,Object>of("projectId", project, "snapshotId", snapshot, "jobId", job,
                    "importStatus", "READY", "mode", "DOCUMENT_IMPORT", "reviewStatus", "UNREVIEWED");
            tx.executeWithoutResult(status -> {
                save(job, "import-result.json", json.valueToTree(result).toPrettyString());
                jobs.finish(job, "PASSED", json.valueToTree(result));
            });
            return result;
        } catch (Exception e) {
            var result = Map.<String,Object>of("projectId", project, "snapshotId", snapshot, "jobId", job, "importStatus", "FAILED",
                    "message", "Documents are saved. Neo4j projection failed; retry this snapshot when the graph is available.");
            tx.executeWithoutResult(status -> {
                save(job, "error.json", json.valueToTree(result).toPrettyString());
                jobs.finish(job, "ERROR", json.valueToTree(result));
            });
            return result;
        }
    }

    List<Map<String,Object>> projects() {
        return db.queryForList("""
                SELECT c.project_id, c.active_snapshot_id FROM project_context_state c
                JOIN document_import i ON i.project_id=c.project_id AND i.snapshot_id=c.source_snapshot_id
                ORDER BY i.created_at DESC, c.project_id
                """);
    }

    List<Map<String,Object>> list() throws Exception {
        var result = new ArrayList<Map<String,Object>>();
        for (var row : db.queryForList("SELECT i.project_id,i.snapshot_id,i.job_id,i.documents::text,i.warnings::text,i.created_at,s.import_status,s.node_count,s.edge_count "
                + "FROM document_import i JOIN context_snapshot s ON s.project_id=i.project_id AND s.id=i.snapshot_id ORDER BY i.created_at DESC LIMIT 100")) {
            var value = new LinkedHashMap<>(row);
            value.put("documents", json.readTree((String) row.get("documents")));
            value.put("warnings", json.readTree((String) row.get("warnings")));
            result.add(value);
        }
        return result;
    }

    private void begin(UUID job, String project) {
        var feedback = benchmark ? List.of() : db.queryForList("SELECT * FROM (SELECT DISTINCT ON (f.job_id) f.job_id,f.rating,f.worked,f.failed,f.suggestion,f.reusable,f.created_at "
                + "FROM job_feedback f JOIN job j ON j.id=f.job_id WHERE j.project_id=? AND j.kind='IMPORT' ORDER BY f.job_id,f.created_at DESC) latest "
                + "WHERE reusable=true ORDER BY created_at DESC LIMIT 10", project);
        String context = json.valueToTree(feedback).toString();
        db.update("INSERT INTO job(id,project_id,workflow,kind,status,target,feedback_context,lease_until) VALUES (?,?,'document-import','IMPORT','RUNNING','context',?::jsonb,now()+interval '5 minutes')", job, project, context);
        save(job, "feedback-context.json", context);
    }

    private void save(UUID job, String name, String body) { jobs.artifact(job, name, "application/json", body.getBytes(StandardCharsets.UTF_8)); }
}
