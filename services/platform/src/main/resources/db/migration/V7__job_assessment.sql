CREATE TABLE job_assessment (
    job_id uuid PRIMARY KEY REFERENCES job(id),
    score jsonb NOT NULL,
    critique jsonb,
    started_at timestamptz
);
