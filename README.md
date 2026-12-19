# Scala backend platform
All thirteen milestones have source checkpoints. Acceptance remains partial. See [acceptance tracker](docs/milestones.md) and [validation](docs/validation-report.md). Keep development services on loopback.

![System architecture](docs/images/platform-1.svg)
Use JDK 21 and sbt 1.10.7. Copy .env.example to .env, fill secrets independently with openssl rand -hex 32 (use openssl rand -base64 32 for JWT_SECRET_BASE64), then run

```sh
set -a
source .env
set +a
docker compose --profile platform config --quiet
docker compose --profile platform up -d --build --wait
curl -i http://localhost:9000/health
curl -i http://localhost:9000/ready
```

Use -Dconfig.resource=production.conf with PLAY_SECRET_KEY and APP_HOST outside development. Play manages coordinated shutdown on TERM.

Build with Scala 2.13.16, Play 2.9.7 and Akka 2.6.21. See [version selection](docs/adr/001-runtime.md).

## Persistence
PostgreSQL 16 uses Play Slick 5.4.0 with HikariCP and PostgreSQL JDBC 42.7.15. For host development use docker compose up -d postgres redis keycloak instead of the full profile. Run sbt "runMain Migrate" and then sbt run with environment variables exported. Keep migrations off on replicas. Set DATABASE_URL, DATABASE_USER and DATABASE_PASSWORD to override local settings. Readiness runs SELECT 1.

## First-party API authentication
Generate JWT_SECRET_BASE64 with openssl rand -base64 32. Coordinate replacement across replicas, which invalidates outstanding access JWTs. Revoke families separately for compromised accounts. POST JSON email and password to /api/v1/auth/login or add displayName for /api/v1/auth/register. Send accessToken as Bearer to GET /api/v1/me. POST refreshToken to /api/v1/auth/refresh or /logout under the same prefix. Access lifetime is ten minutes, family lifetime thirty days. First-party accounts only. Service clients require a separate client credentials flow.

Example using jq and a disposable first-party user on loopback

```sh
PASSWORD=$(openssl rand -hex 20)
export PASSWORD
PAIR=$(jq -n '{email:"local@example.org", displayName:"Local", password:env.PASSWORD}' |
  curl -fsS -H 'Content-Type: application/json' --data-binary @- http://localhost:9000/api/v1/auth/register)
ACCESS=$(printf '%s' "$PAIR" | jq -r .accessToken)
KEY=$(openssl rand -hex 12)
curl -fsS -H "Authorization: Bearer $ACCESS" http://localhost:9000/api/v1/me
```

## Browser authentication
Set OIDC_CLIENT_SECRET before first Keycloak startup. Create a user in the platform realm via the local admin console. Visit /auth/oidc/login then /auth/oidc/me. POST /auth/oidc/logout with matching Origin ends the local session only. Configure HTTPS OIDC_ISSUER and BROWSER_ORIGIN in production and use a managed Keycloak database.

## Authorization
Bootstrap one independently verified account via scripts/bootstrap.sql as database operator. Admins PUT or DELETE /api/v1/users/{uuid}/roles/{admin|operator|auditor} for other accounts. Grants and revocations write account_events. Default deny for cross-origin access, no trusted proxy addresses.

## Rate limiting
Redis 7 is required for API traffic. Set REDIS_URI for the application and REDIS_SERVER to a local redis-server executable for tests. Auth uses IP buckets and API traffic uses verified subject or IP. Both fail closed. Tune limits in application.conf.

## Worker supervision
Four supervised workers validate restricted CSV records. Bounded mailboxes drop overflow, callers time out after three seconds. Resume invalid input, restart unexpected exceptions, replace stopped children. Failed messages are never automatically replayed.

## Durable jobs
PostgreSQL owns jobs, upload chunks and processed rows. Akka Streams batches at most 500 rows per transaction. At-least-once recovery uses fenced writes.

Submit UTF-8 CSV without headers or quoting. Each line has an alphanumeric or underscore key up to 64 characters, a comma and a value up to 512 characters. Upload limit is 32 MiB. Use a new key per logical request.

```sh
curl -i -H "Authorization: Bearer $ACCESS" -H "Idempotency-Key: $KEY" -H 'Content-Type: text/csv' --data-binary @input.csv http://localhost:9000/api/v1/jobs
```

Poll Location or append /progress or /errors. POST /cancel or /retry to change state. Submit an export by POSTing with ?source=COMPLETED_IMPORT_UUID and a fresh key. Append /download to the completed export URL. Operators manage all jobs and auditors read all jobs. See [state diagram](docs/architecture/jobs.md).

## Resilience
See docs/architecture/resilience.md for breaker thresholds, retries and timeout behavior.

## Testing
See docs/operations/testing.md for integration, coverage and load commands.

## Telemetry
See docs/operations/telemetry.md for Prometheus, Grafana and OpenTelemetry agent setup.

## CI and release artifacts
GitHub Actions is configured to validate main, pull requests and version tags. See docs/architecture/ci.md for the offline release process.

## Operations and contracts
- [Architecture and schema](docs/architecture/platform.md)
- [OpenAPI 3](docs/api/openapi.yaml)
- [Deployment, backup and restore](docs/operations/deployment.md)
- [Security review](SECURITY.md)
- [Validation report](docs/validation-report.md)

The resolved build includes HikariCP 6.2.1, Nimbus JOSE JWT 10.11.1, jBCrypt 0.4, Jedis 5.2.0, ScalaTest 3.2.19, Testcontainers 1.21.3, Prometheus simpleclient 0.16.0 and OpenTelemetry API 1.46.0. Use the local profile for development only. Real deployment requires dependency review and validation of infrastructure, security controls and workload capacity.

## Recovery
Each exported checkpoint has a source ZIP, full Git bundle and commit record under ../platform-artifacts. Use git bundle verify inside a repository, then git clone PATH_TO_BUNDLE recovered-platform and git switch main. Verify the commit against the matching .commit record. The source ZIP has no Git metadata. The local historical README is excluded because it contains sample passwords.

## Known limitations
- Authorization is bearer-based for job and administration APIs. Browser sessions authorize the browser profile only.
- The CSV contract supports two unquoted fields. Failed job errors are coarse and previous committed rows may remain.
- Validation errors currently lack per-field detail. Request logs include inactive trace IDs when no SDK is installed. Pool utilization and full distributed trace propagation need further instrumentation.
- Review dependency advisories, admin procedures and storage retention before operating on real data. Local Compose uses the PostgreSQL bootstrap role. Provision distinct migration and runtime credentials outside local development.

See [security-related dependency changes](docs/adr/002-image-dependencies.md) for version overrides.

## Local validation
The Docker-enabled suite passed 11 tests with 67.00% statement and 48.82% branch coverage. The final application image passed the local Compose smoke scenario. The image scan covered HIGH and CRITICAL Ubuntu and Java findings. See docs/validation-report.md for commands, load samples, limitations and deployment checks.

The Play distribution ZIP is separate from the source ZIP. Native Packager excludes local historical documentation, environment and key files. Verify archive entries before release.
