# Scala backend platform
[Local setup, testing and multi-session walkthrough](howto.md)

All thirteen milestones have source checkpoints. Acceptance remains partial. See [acceptance tracker](docs/milestones.md) and [validation](docs/validation-report.md). Keep development services on loopback.

![System architecture](docs/images/platform-1.svg)
Use JDK 25 and sbt 1.10.7. Copy .env.example to .env, leave the upload origin and byte limits at their local defaults, fill secrets independently with openssl rand -hex 32 (use openssl rand -base64 32 for JWT_SECRET_BASE64), then run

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

Build with Scala 2.13.18, Play 2.9.12 and Akka 2.6.21. See [version selection](docs/adr/001-runtime.md).

## Persistence
PostgreSQL 16 uses Play Slick 5.4.0 with HikariCP and PostgreSQL JDBC 42.7.15. For host development use docker compose --profile identity up -d postgres redis keycloak instead of the full profile. Run sbt "runMain Migrate" and then sbt run with environment variables exported. Keep migrations off on replicas. Set DATABASE_URL, DATABASE_USER and DATABASE_PASSWORD to override local settings. Readiness runs SELECT 1.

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
Redis 7 is required for API traffic. Set REDIS_URI for the application and REDIS_SERVER to a local redis-server executable for tests without containers. Auth uses IP buckets and API traffic uses verified subject or IP. Both fail closed. Tune limits in application.conf.

## Signed large-file uploads

[Technical system design](docs/architecture/system-design.md) · [Code review](docs/code-review.md) · [Route index](docs/api/routes.md) · [OpenAPI](docs/api/openapi.yaml)

Apply evolution 6 with the migration job before updating replicas. Configure UPLOAD_SIGNING_KEY with at least 32 random bytes encoded as hex and set UPLOAD_ORIGIN to the externally reachable API origin. Use HTTPS outside local development. Generate the upload key independently with openssl rand -hex 32. When no upload key is configured, the application can use PLAY_SECRET_KEY. Keep all replica keys consistent. The server signs a URL for PUT, validates the exact length and SHA-256 and stores bytes in PostgreSQL chunks. No S3 account is required.

With ACCESS from the login example and a local file, use a Bash shell with jq, curl and shasum. The grant URL is a credential. Keep shell tracing disabled. The following example supplies it to curl on standard input.

```bash
set -euo pipefail
API=http://localhost:9000
FILE=input.csv
SIZE=$(wc -c < "$FILE" | tr -d ' ')
HASH=$(shasum -a 256 "$FILE" | awk '{print $1}')
GRANT=$(jq -n --argjson size "$SIZE" --arg sha256 "$HASH" '{size:$size,sha256:$sha256}' |
  curl -fsS -H "Authorization: Bearer $ACCESS" -H 'Content-Type: application/json' \
    --data-binary @- "$API/api/v1/uploads/presign")
ID=$(jq -er '.id' <<< "$GRANT")
jq -er '"url = " + (.url | @json)' <<< "$GRANT" |
  curl -fsS --config - -H 'Content-Type: application/octet-stream' --upload-file "$FILE"
unset GRANT
curl -fsS -H "Authorization: Bearer $ACCESS" "$API/api/v1/uploads/$ID" -o received.bin
test "$(shasum -a 256 received.bin | awk '{print $1}')" = "$HASH"
# Optional for files matching the CSV contract
curl -fsS -X POST -H "Authorization: Bearer $ACCESS" "$API/api/v1/uploads/$ID/import"
```

| Setting | Default | Meaning |
|---|---:|---|
| UPLOAD_MAX_BYTES | 1073741824 | Maximum object size, 1 GiB |
| UPLOAD_OWNER_BYTES | 4294967296 | Declared bytes retained per owner, 4 GiB |
| uploads.concurrent | 4 | PUT streams admitted per replica |
| Grant duration | 15 minutes | Time to start the single-use PUT |
| Unlinked retention | 24 hours | Time to read a verified file or link it to a job |

The job-enabled cleanup task reclaims expired reservations. Linked objects follow job retention. Uploading again after failure requires a new grant. For resumable transfers use the separate S3 multipart API. Disable reverse proxy body buffering for this route, align proxy limits with the configured size and redact signed queries from logs.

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
The Docker-enabled suite passed 13 tests after the upload changes. The earlier milestone coverage figures predate these changes. The final application image passed the local Compose smoke scenario. The image scan covered HIGH and CRITICAL Ubuntu and Java findings. See docs/validation-report.md for commands, load samples, limitations and deployment checks.

The Play distribution ZIP is separate from the source ZIP. Native Packager excludes local historical documentation, environment and key files. Verify archive entries before release.

## macOS with Colima and Linux Docker

On macOS install the CLI tools and start a Docker VM with Kubernetes disabled. Size flags below are for a new profile. If the CLI cannot discover Compose or Buildx, merge the directory printed by the second command into the JSON array `cliPluginsExtraDirs` in ~/.docker/config.json. Preserve existing settings.

```sh
brew install colima docker docker-compose docker-buildx lazydocker
echo "$(brew --prefix)/lib/docker/cli-plugins"
colima start --runtime docker --kubernetes=false --cpu 4 --memory 6 --disk 30
colima status
source scripts/container-env.sh
docker version
docker compose version
docker buildx version
lazydocker
```

Source the helper in each terminal before starting sbt or Docker. On macOS it clears DOCKER_CONTEXT in that shell, sets DOCKER_HOST to `unix://$HOME/.colima/default/docker.sock`, TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE to `/var/run/docker.sock` inside the VM and TESTCONTAINERS_HOST_OVERRIDE to `127.0.0.1` for forwarded ports. Set COLIMA_PROFILE before sourcing for a named profile. On Linux use Docker Engine with Compose and Buildx. The helper preserves Linux socket settings. It runs docker info and enables CONTAINERS=true on both systems. Keep Ryuk enabled. Run `sbt test` with Java 25. Testcontainers starts disposable PostgreSQL, Redis, Keycloak and Moto instances independently of Compose.

Start only the services you need. Redis alone requires no .env. For PostgreSQL set POSTGRES_PASSWORD. Identity requires OIDC_CLIENT_SECRET and KEYCLOAK_ADMIN_PASSWORD. Monitoring requires GRAFANA_PASSWORD and exported METRICS_TOKEN.

```sh
docker compose up -d redis
docker compose up -d postgres redis
docker compose --profile identity up -d keycloak
docker compose --profile monitoring up -d prometheus grafana
docker compose --profile platform --profile s3mock down
# macOS only, after closing other container workloads
colima stop
unset DOCKER_HOST TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE TESTCONTAINERS_HOST_OVERRIDE CONTAINERS
```

See [Colima](https://github.com/abiosoft/colima) and [Testcontainers runtime configuration](https://java.testcontainers.org/supported_docker_environment/). Local workflows use no Kubernetes cluster.

## S3 uploads

Apply evolution 7 before rolling out the new API and workers. S3 defaults to disabled. Set S3_ENABLED=true, AWS_REGION and S3_BUCKET with workload credentials. See the [S3 guide](docs/api/s3.md) for examples, permissions, multipart recovery and the local emulator. The [route catalog](docs/api/routes.md) and [OpenAPI contract](docs/api/openapi.yaml) include request and response types.

## API devices and deployment compatibility

**Plan for first-party users to sign in again during this upgrade.** Old access tokens lack the sid claim. Old refresh families have no registered Redis device. Drain earlier replicas before switching traffic, since they do not enforce device revocation. Browser OIDC sessions remain separate.

Each login or registration creates one device session. Set MAX_DEVICES from 1 to 100, default 5. Opening a sixth session evicts the least recently issued or refreshed device. Refresh replaces both tokens. Serialize refresh attempts and discard the previous pair. Logout, reuse or device removal blocks further access through that session.

| Method | Route | Response |
|---|---|---|
| GET | /api/v1/sessions | 200 with an array of id and current fields |
| DELETE | /api/v1/sessions/{id} | 204 for an owned session, 404 for an absent or foreign one |

Both require a valid API bearer and profile.read. Redis is mandatory for bearer authentication. Losing session state forces another login. Keep Redis private and dedicated to trusted applications. This implementation targets a single Redis primary. See [architecture](docs/architecture/system-design.md) for recovery and transaction boundaries.

## Development contracts and diagnostics

Change docs/api/openapi.yaml and the appropriate Play router, then run `python3 scripts/route-contracts.py` to refresh the inline ### YAML blocks. CI runs the generator with --check. Keep docs/api/routes.md synchronized.

Set LOG_DIR to a writable directory private to the service. Logback defaults to platform-logs under the JVM temporary directory. See [telemetry](docs/operations/telemetry.md) for file retention, trace identifiers and operational limits.
