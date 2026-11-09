CREATE TABLE scenario_version (
    id uuid PRIMARY KEY,
    project_id text NOT NULL REFERENCES project(id),
    workflow text NOT NULL,
    version integer NOT NULL DEFAULT 1,
    body jsonb NOT NULL,
    content_sha256 char(64) NOT NULL,
    approved_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE job (
    id uuid PRIMARY KEY,
    project_id text NOT NULL REFERENCES project(id),
    scenario_id uuid REFERENCES scenario_version(id),
    workflow text NOT NULL,
    kind text NOT NULL CHECK (kind IN ('SCENARIO','GENERATION','EXECUTION')),
    status text NOT NULL CHECK (status IN ('QUEUED','RUNNING','PASSED','FAILED','ERROR','TIMED_OUT')),
    target text NOT NULL DEFAULT 'reference',
    feedback_context jsonb NOT NULL DEFAULT '[]',
    result jsonb NOT NULL DEFAULT '{}',
    lease_token uuid,
    lease_until timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz
);
CREATE INDEX job_queue_idx ON job(status, created_at);
CREATE TABLE artifact (
    id uuid PRIMARY KEY,
    job_id uuid NOT NULL REFERENCES job(id),
    name varchar(100) NOT NULL,
    media_type varchar(100) NOT NULL,
    sha256 char(64) NOT NULL,
    content bytea NOT NULL CHECK (octet_length(content) <= 5000000),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (job_id, name)
);
CREATE TABLE job_feedback (
    id uuid PRIMARY KEY,
    job_id uuid NOT NULL REFERENCES job(id),
    rating integer NOT NULL CHECK (rating BETWEEN 1 AND 5),
    worked varchar(2000) NOT NULL,
    failed varchar(2000) NOT NULL,
    suggestion varchar(2000) NOT NULL,
    reusable boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX feedback_job_idx ON job_feedback(job_id, created_at DESC);

CREATE FUNCTION preserve_scenario_content() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id OR NEW.project_id IS DISTINCT FROM OLD.project_id
       OR NEW.workflow IS DISTINCT FROM OLD.workflow OR NEW.version IS DISTINCT FROM OLD.version
       OR NEW.content_sha256 IS DISTINCT FROM OLD.content_sha256
       OR (NEW.body - 'approval') IS DISTINCT FROM (OLD.body - 'approval') THEN
        RAISE EXCEPTION 'Create a new scenario version to change its content';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER immutable_scenario BEFORE UPDATE ON scenario_version
    FOR EACH ROW EXECUTE FUNCTION preserve_scenario_content();
