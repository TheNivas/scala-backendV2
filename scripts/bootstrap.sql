-- Run with psql -v ON_ERROR_STOP=1 -v uid=<verified UUID> -f scripts/bootstrap.sql
BEGIN;
SELECT pg_advisory_xact_lock(43781);
WITH first_admin AS (
 INSERT INTO user_roles SELECT id,'admin' FROM users
 WHERE id=:'uid'::uuid AND NOT EXISTS (SELECT FROM user_roles WHERE role='admin')
 RETURNING user_id
)
INSERT INTO account_events(user_id,event) SELECT user_id,'bootstrap by ' || current_user FROM first_admin;
COMMIT;
