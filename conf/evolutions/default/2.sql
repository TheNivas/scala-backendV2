# --- !Ups
CREATE TABLE families (
 id uuid PRIMARY KEY,
 owner_id uuid NOT NULL REFERENCES users(id),
 expires timestamptz NOT NULL DEFAULT now() + interval '30 days',
 revoked boolean NOT NULL DEFAULT false
);
CREATE TABLE refresh_tokens (
 digest text PRIMARY KEY,
 family uuid NOT NULL REFERENCES families(id) ON DELETE CASCADE,
 consumed boolean NOT NULL DEFAULT false
);
CREATE INDEX token_family ON refresh_tokens(family);
# --- !Downs
DROP TABLE refresh_tokens;
DROP TABLE families;
