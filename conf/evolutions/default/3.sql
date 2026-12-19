# --- !Ups
CREATE TABLE oidc_login (
 state text PRIMARY KEY, binding text NOT NULL, nonce text NOT NULL, verifier text NOT NULL,
 expires timestamptz NOT NULL DEFAULT now()+interval '5 minutes'
);
CREATE TABLE identities (
 issuer text NOT NULL, subject text NOT NULL, user_id uuid NOT NULL REFERENCES users(id),
 PRIMARY KEY(issuer,subject)
);
CREATE TABLE sessions (
 digest text PRIMARY KEY, user_id uuid NOT NULL REFERENCES users(id),
 expires timestamptz NOT NULL DEFAULT now()+interval '8 hours'
);
CREATE INDEX session_expiry ON sessions(expires);
# --- !Downs
DROP TABLE sessions;
DROP TABLE identities;
DROP TABLE oidc_login;
