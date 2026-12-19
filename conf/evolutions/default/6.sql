# --- !Ups
CREATE TABLE uploads (
 id uuid PRIMARY KEY,
 owner_id uuid NOT NULL REFERENCES users(id),
 bytes_expected bigint NOT NULL CHECK (bytes_expected > 0),
 sha256 text NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
 state text NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','WRITING','READY','FAILED')),
 expires timestamptz NOT NULL,
 discard_after timestamptz NOT NULL,
 job_id uuid UNIQUE REFERENCES jobs(id)
);
CREATE INDEX uploads_expiry ON uploads(discard_after) WHERE job_id IS NULL;
CREATE INDEX uploads_owner ON uploads(owner_id);
CREATE INDEX jobs_input_ref ON jobs(input_ref);
INSERT INTO permissions VALUES ('uploads.own');
INSERT INTO role_permissions VALUES ('user','uploads.own');
# --- !Downs
DELETE FROM role_permissions WHERE permission='uploads.own';
DELETE FROM permissions WHERE name='uploads.own';
DROP INDEX jobs_input_ref;
DROP TABLE uploads;
