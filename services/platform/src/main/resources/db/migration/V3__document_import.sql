ALTER TABLE job DROP CONSTRAINT job_kind_check;
ALTER TABLE job ADD CONSTRAINT job_kind_check CHECK (kind IN ('SCENARIO','GENERATION','EXECUTION','IMPORT'));

CREATE TABLE document_import (
    project_id text NOT NULL,
    snapshot_id text NOT NULL,
    job_id uuid NOT NULL REFERENCES job(id),
    documents jsonb NOT NULL,
    warnings jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (project_id, snapshot_id),
    FOREIGN KEY (project_id, snapshot_id) REFERENCES context_snapshot(project_id, id)
);

CREATE FUNCTION preserve_source_content() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Source document versions are immutable; import a new version';
END $$;
CREATE TRIGGER immutable_source BEFORE UPDATE OR DELETE ON source_document_version
    FOR EACH ROW EXECUTE FUNCTION preserve_source_content();
