CREATE TABLE project (
    id text PRIMARY KEY,
    name text NOT NULL
);
CREATE TABLE source_document_version (
    project_id text NOT NULL REFERENCES project(id),
    id text NOT NULL,
    content_sha256 char(64) NOT NULL,
    body text NOT NULL,
    PRIMARY KEY (project_id, id)
);
CREATE TABLE context_snapshot (
    project_id text NOT NULL REFERENCES project(id),
    id text NOT NULL,
    content_sha256 char(64) NOT NULL,
    canonical_json jsonb NOT NULL,
    import_status text NOT NULL DEFAULT 'PENDING'
        CHECK (import_status IN ('PENDING','IMPORTING','READY','FAILED')),
    node_count integer,
    edge_count integer,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (project_id, id)
);
CREATE FUNCTION preserve_snapshot_content() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.project_id IS DISTINCT FROM OLD.project_id OR NEW.id IS DISTINCT FROM OLD.id
       OR NEW.content_sha256 IS DISTINCT FROM OLD.content_sha256
       OR NEW.canonical_json IS DISTINCT FROM OLD.canonical_json THEN
        RAISE EXCEPTION 'Snapshot content is immutable; create a new version';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER immutable_snapshot BEFORE UPDATE ON context_snapshot
    FOR EACH ROW EXECUTE FUNCTION preserve_snapshot_content();
CREATE TABLE context_retrieval (
    id uuid PRIMARY KEY,
    project_id text NOT NULL,
    snapshot_id text NOT NULL,
    operation_id text NOT NULL,
    bundle jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (project_id, snapshot_id) REFERENCES context_snapshot(project_id, id)
);
CREATE INDEX retrieval_snapshot_idx ON context_retrieval(project_id, snapshot_id);
