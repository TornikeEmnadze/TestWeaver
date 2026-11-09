CREATE TABLE members (
    id uuid PRIMARY KEY,
    run_id uuid NOT NULL,
    name varchar(100) NOT NULL
);
CREATE TABLE books (
    id uuid PRIMARY KEY,
    run_id uuid NOT NULL,
    isbn varchar(13) NOT NULL UNIQUE,
    vendor_id varchar(100) NOT NULL,
    title varchar(500) NOT NULL,
    total_copies integer NOT NULL DEFAULT 1 CHECK (total_copies >= 0),
    available_copies integer NOT NULL DEFAULT 1,
    CHECK (available_copies BETWEEN 0 AND total_copies)
);
CREATE TABLE loans (
    id uuid PRIMARY KEY,
    run_id uuid NOT NULL,
    member_id uuid NOT NULL REFERENCES members(id),
    book_id uuid NOT NULL REFERENCES books(id),
    status varchar(8) NOT NULL CHECK (status IN ('ACTIVE','RETURNED')),
    idempotency_key varchar(100) NOT NULL,
    UNIQUE (run_id, idempotency_key)
);
CREATE UNIQUE INDEX one_active_loan ON loans(member_id, book_id) WHERE status='ACTIVE';
CREATE INDEX members_run_idx ON members(run_id);
CREATE INDEX books_run_idx ON books(run_id);
CREATE INDEX loans_run_idx ON loans(run_id);

CREATE ROLE library_assertions NOLOGIN;
GRANT USAGE ON SCHEMA public TO library_assertions;
GRANT SELECT ON members, books, loans TO library_assertions;
ALTER ROLE library_assertions SET default_transaction_read_only = on;
ALTER ROLE library_assertions SET statement_timeout = '3s';
