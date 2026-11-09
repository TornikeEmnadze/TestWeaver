ALTER TABLE job DROP CONSTRAINT job_kind_check;
ALTER TABLE job ADD CONSTRAINT job_kind_check CHECK (kind IN ('SCENARIO','GENERATION','EXECUTION','IMPORT','EXTRACTION','REVIEW'));

CREATE TABLE project_context_state (
    project_id text PRIMARY KEY REFERENCES project(id),
    source_snapshot_id text NOT NULL,
    active_snapshot_id text,
    FOREIGN KEY (project_id, source_snapshot_id) REFERENCES context_snapshot(project_id,id),
    FOREIGN KEY (project_id, active_snapshot_id) REFERENCES context_snapshot(project_id,id)
);
INSERT INTO project_context_state(project_id,source_snapshot_id)
SELECT DISTINCT ON (project_id) project_id,snapshot_id FROM document_import ORDER BY project_id,created_at DESC;

CREATE TABLE graph_review (
    project_id text NOT NULL,
    snapshot_id text NOT NULL,
    source_snapshot_id text NOT NULL,
    expected_active_snapshot_id text,
    job_id uuid NOT NULL REFERENCES job(id),
    reviewer text NOT NULL,
    review_input jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(project_id,snapshot_id),
    FOREIGN KEY(project_id,snapshot_id) REFERENCES context_snapshot(project_id,id),
    FOREIGN KEY(project_id,source_snapshot_id) REFERENCES context_snapshot(project_id,id)
);
