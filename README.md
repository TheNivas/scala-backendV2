# Scala backend platform
Reconstruction in progress. See [acceptance tracker](docs/milestones.md) and [validation](docs/validation-report.md). Keep development services on loopback.

Use JDK 21 and sbt 1.10.7. Copy .env.example to .env, fill blank secrets independently with openssl rand -hex 32, then run

```sh
set -a
source .env
set +a
docker compose config --quiet
docker compose up -d
sbt run
curl -i http://localhost:9000/health
curl -i http://localhost:9000/ready
```

Use -Dconfig.resource=production.conf with PLAY_SECRET_KEY and APP_HOST outside development. Play manages coordinated shutdown on TERM.

Build with Scala 2.13.16, Play 2.9.7 and Akka 2.6.21. See [version selection](docs/adr/001-runtime.md).

## M02
PostgreSQL 16 uses Play Slick 5.4.0 with HikariCP and PostgreSQL JDBC 42.7.7. Run MIGRATE=true sbt run once on a trusted development host, then stop and restart without MIGRATE. Keep migrations off on replicas. Set DATABASE_URL, DATABASE_USER and DATABASE_PASSWORD to override local settings. Readiness runs SELECT 1.

## M03
Generate JWT_SECRET_BASE64 with openssl rand -base64 32. Coordinate replacement across replicas, which invalidates outstanding access JWTs. Revoke families separately for compromised accounts. POST JSON email and password to /api/v1/auth/login or add displayName for /api/v1/auth/register. Send accessToken as Bearer to GET /api/v1/me. POST refreshToken to /api/v1/auth/refresh or /logout under the same prefix. Access lifetime is ten minutes, family lifetime thirty days. First-party accounts only. Service clients require a separate client credentials flow.

## M04
Set OIDC_CLIENT_SECRET before first Keycloak startup. Create a user in the platform realm via the local admin console. Visit /auth/oidc/login then /auth/oidc/me. POST /auth/oidc/logout with matching Origin ends the local session only. Configure HTTPS OIDC_ISSUER and BROWSER_ORIGIN in production and use a managed Keycloak database.

## M05
Bootstrap one independently verified account via scripts/bootstrap.sql as database operator. Admins PUT or DELETE /api/v1/users/{uuid}/roles/{admin|operator|auditor} for other accounts. Grants and revocations write account_events. Default deny for cross-origin access, no trusted proxy addresses.

## M06
Redis 7 is required for API traffic. Set REDIS_URI for the application and REDIS_SERVER to a local redis-server executable for tests. Auth uses IP buckets and API traffic uses verified subject or IP. Both fail closed. Tune limits in application.conf.

## M07
Four supervised workers validate restricted CSV records. Bounded mailboxes drop overflow, callers time out after three seconds. Resume invalid input, restart unexpected exceptions, replace stopped children. Failed messages are never automatically replayed.

Submit UTF-8 CSV without headers or quoting. Each line has an alphanumeric or underscore key up to 64 characters, a comma and a value up to 512 characters. Upload limit is 32 MiB. Use a new key per logical request.

```sh
curl -i -H "Authorization: Bearer $ACCESS" -H "Idempotency-Key: $KEY" -H 'Content-Type: text/csv' --data-binary @input.csv http://localhost:9000/api/v1/jobs
```

Poll Location or append /progress or /errors. POST /cancel or /retry to change state. Submit an export by POSTing with ?source=COMPLETED_IMPORT_UUID and a fresh key. Append /download to the completed export URL. Operators manage all jobs and auditors read all jobs. See [state diagram](docs/architecture/jobs.md).

## M08
PostgreSQL owns jobs, upload chunks and processed rows. Akka Streams batches at most 500 rows per transaction. At-least-once recovery uses fenced writes.

## M09
See docs/architecture/resilience.md for breaker thresholds, retries and timeout behavior.

## M10
See docs/operations/testing.md for integration, coverage and load commands.

## M11
See docs/operations/telemetry.md for Prometheus, Grafana and OpenTelemetry agent setup.

## M12
GitHub Actions validates main, pull requests and version tags. See docs/architecture/ci.md for the offline release process.
