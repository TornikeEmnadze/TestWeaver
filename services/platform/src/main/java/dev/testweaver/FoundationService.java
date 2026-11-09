package dev.testweaver;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.*;
import org.neo4j.driver.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class FoundationService implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Driver driver;
    private final ObjectMapper mapper;
    private final String database;
    private final Map<String,String> queries = new LinkedHashMap<>();
    private static final TransactionConfig BOUNDED = TransactionConfig.builder().withTimeout(Duration.ofSeconds(5)).build();

    FoundationService(JdbcTemplate jdbc, TransactionTemplate transactions, Driver driver, ObjectMapper mapper,
                      @Value("${testweaver.neo4j.database}") String database) throws Exception {
        this.jdbc = jdbc; this.transactions = transactions; this.driver = driver; this.mapper = mapper; this.database = database;
        for (String name : List.of("prerequisites", "producers", "rules", "db-checks", "external-calls"))
            queries.put(name, SeedSnapshot.resource("graph/" + name + ".cypher"));
    }

    private Session session() { return driver.session(SessionConfig.forDatabase(database)); }

    @Override public void run(ApplicationArguments args) throws Exception {
        importSeed(SeedSnapshot.load(mapper));
        importSeed(SeedSnapshot.load(mapper, "library/snapshot.json", "library/business-rules.md"));
    }

    private void importSeed(SeedSnapshot seed) {
        jdbc.update("INSERT INTO project(id,name) VALUES (?,?) ON CONFLICT DO NOTHING", seed.projectId(), seed.projectId());
        jdbc.update("INSERT INTO source_document_version(project_id,id,content_sha256,body) VALUES (?,?,?,?) ON CONFLICT DO NOTHING",
                seed.projectId(), seed.documentId(), seed.documentHash(), seed.document());
        String existingDoc = jdbc.queryForObject("SELECT content_sha256 FROM source_document_version WHERE project_id=? AND id=?",
                String.class, seed.projectId(), seed.documentId());
        if (!seed.documentHash().equals(existingDoc)) throw new IllegalStateException("Source changed: create a new document version");
        jdbc.update("INSERT INTO context_snapshot(project_id,id,content_sha256,canonical_json) VALUES (?,?,?,?::jsonb) ON CONFLICT DO NOTHING",
                seed.projectId(), seed.snapshotId(), seed.hash(), seed.json());
        String existingHash = jdbc.queryForObject("SELECT content_sha256 FROM context_snapshot WHERE project_id=? AND id=?",
                String.class, seed.projectId(), seed.snapshotId());
        if (!seed.hash().equals(existingHash)) throw new IllegalStateException("Snapshot changed: create a new snapshot version");
        try {
            transactions.executeWithoutResult(status -> {
                jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))", seed.projectId() + ":" + seed.snapshotId());
                jdbc.update("UPDATE context_snapshot SET import_status='IMPORTING' WHERE project_id=? AND id=?", seed.projectId(), seed.snapshotId());
                project(seed);
                jdbc.update("UPDATE context_snapshot SET import_status='READY',node_count=?,edge_count=? WHERE project_id=? AND id=?",
                        seed.nodes().size(), seed.edges().size(), seed.projectId(), seed.snapshotId());
            });
        } catch (Exception e) {
            jdbc.update("UPDATE context_snapshot SET import_status='FAILED' WHERE project_id=? AND id=?", seed.projectId(), seed.snapshotId());
            LoggerFactory.getLogger(getClass()).warn("Foundation projection unavailable; check Neo4j connectivity and restart platform to retry. Failure type: {}", e.getClass().getSimpleName());
        }
    }

    private void project(SeedSnapshot seed) {
        Set<String> ids = new HashSet<>();
        for (var node : seed.nodes()) {
            if (!SeedSnapshot.KINDS.contains(node.get("kind")) || !ids.add((String) node.get("id"))
                    || !seed.projectId().equals(node.get("projectId")) || !seed.snapshotId().equals(node.get("snapshotId")))
                throw new IllegalArgumentException("Invalid graph node or scope");
        }
        Set<String> edgeIds = new HashSet<>();
        for (var edge : seed.edges()) {
            if (!SeedSnapshot.EDGES.contains(edge.get("type")) || !ids.contains(edge.get("from")) || !ids.contains(edge.get("to"))
                    || !edgeIds.add((String) edge.get("id")) || !seed.projectId().equals(edge.get("projectId"))
                    || !seed.snapshotId().equals(edge.get("snapshotId"))) throw new IllegalArgumentException("Invalid graph relationship or scope");
        }
        try (var session = session()) {
            for (String ddl : SeedSnapshot.resource("graph/constraints.cypher").split(";"))
                if (!ddl.isBlank()) session.run(ddl).consume();
            session.executeWrite(tx -> {
                for (var node : seed.nodes()) {
                    // Labels/types come exclusively from the checked allowlist, never request/model input.
                    tx.run("MERGE (n:Fact:" + node.get("kind") + " {projectId:$projectId,snapshotId:$snapshotId,id:$id}) SET n=$props",
                            params(node, "props", node)).consume();
                }
                for (var edge : seed.edges()) {
                    var args = params(edge, "props", edge);
                    args.put("from", edge.get("from")); args.put("to", edge.get("to"));
                    tx.run("MATCH (a:Fact {projectId:$projectId,snapshotId:$snapshotId,id:$from}), "
                            + "(b:Fact {projectId:$projectId,snapshotId:$snapshotId,id:$to}) "
                            + "MERGE (a)-[r:" + edge.get("type") + " {projectId:$projectId,snapshotId:$snapshotId,id:$id}]->(b) SET r=$props", args).consume();
                }
                var scope = Map.<String,Object>of("projectId", seed.projectId(), "snapshotId", seed.snapshotId());
                long nodes = tx.run("MATCH (n:Fact {projectId:$projectId,snapshotId:$snapshotId}) RETURN count(n) AS count", scope).single().get("count").asLong();
                long edges = tx.run("MATCH (a:Fact {projectId:$projectId,snapshotId:$snapshotId})-[r]->(b:Fact {projectId:$projectId,snapshotId:$snapshotId}) WHERE r.projectId=$projectId AND r.snapshotId=$snapshotId RETURN count(r) AS count", scope).single().get("count").asLong();
                if (nodes != seed.nodes().size() || edges != seed.edges().size()) throw new IllegalStateException("Projection count mismatch");
                return null;
            }, BOUNDED);
        } catch (java.io.IOException e) { throw new IllegalStateException("Missing graph schema", e); }
    }

    private static Map<String,Object> params(Map<String,Object> fact, String key, Object value) {
        var args = new HashMap<String,Object>();
        for (String field : List.of("projectId", "snapshotId", "id")) args.put(field, fact.get(field));
        args.put(key, value); return args;
    }

    Map<String,Object> retrieve(String projectId, String snapshotId, String operationId) throws Exception {
        var statuses = jdbc.queryForList("SELECT import_status FROM context_snapshot WHERE project_id=? AND id=?", projectId, snapshotId);
        if (statuses.isEmpty()) throw new MissingContext();
        if (!"READY".equals(statuses.getFirst().get("import_status"))) throw new ContextUnavailable();
        var scope = Map.<String,Object>of("projectId", projectId, "snapshotId", snapshotId, "operationId", operationId);
        Map<String,Object> bundle;
        try (var session = session()) {
            bundle = session.executeRead(tx -> {
                var found = tx.run("MATCH (op:Fact:Operation {projectId:$projectId,snapshotId:$snapshotId,id:$operationId,reviewStatus:'APPROVED'}) RETURN properties(op) AS operation", scope).list();
                if (found.isEmpty()) throw new MissingContext();
                var result = new LinkedHashMap<String,Object>(scope);
                result.put("operation", found.getFirst().get("operation").asMap());
                for (var query : queries.entrySet()) {
                    var rows = tx.run(query.getValue(), scope).list(org.neo4j.driver.Record::asMap);
                    if (rows.size() > 100) throw new ContextLimit();
                    if (query.getKey().equals("prerequisites")) validatePaths(rows);
                    result.put(query.getKey(), rows);
                }
                result.put("mode", "FIXTURE".equals(found.getFirst().get("operation").asMap().get("origin")) ? "MANUAL_FIXTURE" : "DOCUMENT_REVIEW");
                result.put("complete", true);
                return result;
            }, BOUNDED);
        }
        UUID retrievalId = UUID.randomUUID();
        bundle.put("retrievalId", retrievalId.toString());
        jdbc.update("INSERT INTO context_retrieval(id,project_id,snapshot_id,operation_id,bundle) VALUES (?,?,?,?,?::jsonb)",
                retrievalId, projectId, snapshotId, operationId, mapper.writeValueAsString(bundle));
        return bundle;
    }

    @SuppressWarnings("unchecked")
    static void validatePaths(List<Map<String,Object>> rows) {
        for (var row : rows) {
            if (((Number) row.get("depth")).intValue() >= 8) throw new ContextLimit();
            Set<Object> seen = new HashSet<>();
            for (var node : (List<Map<String,Object>>) row.get("nodes"))
                if (!seen.add(node.get("id"))) throw new ContextCycle();
        }
    }

    List<Map<String,Object>> snapshots() {
        return jdbc.queryForList("SELECT project_id,id,content_sha256,import_status,node_count,edge_count FROM context_snapshot ORDER BY project_id,id LIMIT 100");
    }

    void requireCurrent(String project, String snapshot) {
        var states=jdbc.queryForList("SELECT active_snapshot_id FROM project_context_state WHERE project_id=? FOR SHARE",project);
        if (!states.isEmpty() && !snapshot.equals(states.getFirst().get("active_snapshot_id")))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Context approval is stale. Review the latest imported documents and create a new scenario.");
    }

    @SuppressWarnings("unchecked")
    void projectStored(String projectId, String snapshotId) throws Exception {
        String canonical = jdbc.queryForObject("SELECT canonical_json::text FROM context_snapshot WHERE project_id=? AND id=?", String.class, projectId, snapshotId);
        var root = mapper.readTree(canonical);
        var seed = new SeedSnapshot(projectId, snapshotId, "", "", "", canonical, "",
                mapper.convertValue(root.path("nodes"), List.class), mapper.convertValue(root.path("edges"), List.class));
        try {
            transactions.executeWithoutResult(status -> {
                jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))", projectId + ":" + snapshotId);
                jdbc.update("UPDATE context_snapshot SET import_status='IMPORTING' WHERE project_id=? AND id=?", projectId, snapshotId);
                project(seed);
                jdbc.update("UPDATE context_snapshot SET import_status='READY',node_count=?,edge_count=? WHERE project_id=? AND id=?",
                        seed.nodes().size(), seed.edges().size(), projectId, snapshotId);
            });
        } catch (RuntimeException e) {
            jdbc.update("UPDATE context_snapshot SET import_status='FAILED' WHERE project_id=? AND id=? AND import_status<>'READY'", projectId, snapshotId);
            throw e;
        }
    }



    Map<String,Object> inspect(String projectId, String snapshotId) {
        var rows = jdbc.queryForList("SELECT import_status FROM context_snapshot WHERE project_id=? AND id=?", projectId, snapshotId);
        if (rows.isEmpty()) throw new MissingContext();
        if (!"READY".equals(rows.getFirst().get("import_status"))) throw new ContextUnavailable();
        var scope = Map.<String,Object>of("projectId", projectId, "snapshotId", snapshotId);
        try (var session = session()) {
            return session.executeRead(tx -> {
                var nodes = tx.run("MATCH (n:Fact {projectId:$projectId,snapshotId:$snapshotId}) RETURN properties(n) AS fact ORDER BY n.id LIMIT 501", scope)
                        .list(record -> record.get("fact").asMap());
                var edges = tx.run("MATCH (a:Fact {projectId:$projectId,snapshotId:$snapshotId})-[r]->(b:Fact {projectId:$projectId,snapshotId:$snapshotId}) "
                        + "WHERE r.projectId=$projectId AND r.snapshotId=$snapshotId RETURN properties(r) AS fact ORDER BY r.id LIMIT 1001", scope)
                        .list(record -> record.get("fact").asMap());
                if (nodes.size() > 500 || edges.size() > 1000) throw new ContextLimit();
                return Map.<String,Object>of("projectId", projectId, "snapshotId", snapshotId, "storage", "NEO4J", "nodes", nodes, "edges", edges);
            }, BOUNDED);
        }
    }

    Map<String,Object> source(String projectId, String documentId) {
        var docs = jdbc.queryForList("SELECT id,content_sha256,body FROM source_document_version WHERE project_id=? AND id=?", projectId, documentId);
        if (docs.isEmpty()) throw new MissingContext();
        return docs.getFirst();
    }

    static class MissingContext extends RuntimeException {}
    static class ContextUnavailable extends RuntimeException {}
    static class ContextLimit extends RuntimeException {}
    static class ContextCycle extends RuntimeException {}
}

