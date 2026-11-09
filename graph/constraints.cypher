CREATE CONSTRAINT fact_identity IF NOT EXISTS FOR (n:Fact) REQUIRE (n.projectId, n.snapshotId, n.id) IS UNIQUE;
CREATE INDEX fact_kind_scope IF NOT EXISTS FOR (n:Fact) ON (n.projectId, n.snapshotId, n.kind);
