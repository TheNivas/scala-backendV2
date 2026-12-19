# --- !Ups
CREATE TABLE users (
 id uuid PRIMARY KEY,
 email text NOT NULL CHECK (email = lower(trim(email))),
 display_name text NOT NULL,
 password_hash text,
 created_at timestamptz NOT NULL DEFAULT now(),
 updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX users_email ON users(email);
CREATE TABLE account_events (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 user_id uuid NOT NULL REFERENCES users(id),
 event text NOT NULL,
 occurred_at timestamptz NOT NULL DEFAULT now()
);
# --- !Downs
DROP TABLE account_events;
DROP TABLE users;
