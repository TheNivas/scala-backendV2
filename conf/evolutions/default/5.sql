# --- !Ups
CREATE TABLE jobs (
 id uuid PRIMARY KEY, owner_id uuid NOT NULL REFERENCES users(id),
 kind text NOT NULL CHECK(kind IN ('IMPORT','EXPORT')), input_ref uuid NOT NULL,
 idem text NOT NULL, UNIQUE(owner_id,idem),
 state text NOT NULL DEFAULT 'QUEUED' CHECK(state IN ('QUEUED','RUNNING','COMPLETED','CANCELLED','FAILED')),
 processed bigint NOT NULL DEFAULT 0 CHECK(processed>=0),
 attempts int NOT NULL DEFAULT 0, fence bigint NOT NULL DEFAULT 0,
 worker uuid, lease_until timestamptz, heartbeat timestamptz,
 eligible timestamptz NOT NULL DEFAULT now(), created timestamptz NOT NULL DEFAULT now(),
 updated timestamptz NOT NULL DEFAULT now(), error text
);
CREATE INDEX claimable ON jobs(state,eligible,lease_until);
CREATE INDEX owned_jobs ON jobs(owner_id,created);
CREATE TABLE chunks(ref uuid, seq bigint, data bytea NOT NULL, created timestamptz DEFAULT now(),PRIMARY KEY(ref,seq));
CREATE TABLE job_rows(job uuid REFERENCES jobs(id), seq bigint, name text NOT NULL, value text NOT NULL,PRIMARY KEY(job,seq));
# --- !Downs
DROP TABLE job_rows,chunks,jobs;
