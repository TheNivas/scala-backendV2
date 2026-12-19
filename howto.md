# Run and test the Scala backend on macOS

Run these commands from the repository root in zsh. For automated tests alone, use sections 1, 2 and 5. For a running application, follow sections 1–4. Keep manual session tests in one terminal so credentials stay available. Use disposable accounts and avoid shell tracing.

## 1. Check tools and select Java

This Mac was checked on 2026-12-19. Versions may change after updates.

| Tool | Observed locally |
|---|---|
| Homebrew | 7.0.21 |
| Colima | 0.10.3, stopped at inspection |
| Docker CLI / Compose / Buildx | 29.10.2 / 5.8.1 / 0.39.1 |
| Lazydocker | 0.25.2 |
| Java | Microsoft 11.0.33.1 default, Zulu 21.0.13.1 cached by Coursier, Homebrew 27.0.1.1 |
| Scala / sbt | Host Scala 3.10.1 and Homebrew sbt 2.1.3. Project uses Scala 2.13.18 and sbt 1.10.7 |
| jq / Python / curl / openssl | 1.7.1-apple / 3.9.6 / 8.7.1 / LibreSSL 3.3.6 |

On a fresh Mac, install missing tools with Homebrew. Skip this block on the checked Mac if using cached Java 21.

```sh
brew install colima docker docker-compose docker-buildx lazydocker sbt openjdk@21 jq
```

If Compose or Buildx is missing from the Docker CLI, see [plugin setup](README.md#macos-with-colima-and-linux-docker). Use sbt for the project compiler. Select JDK 21 in each sbt terminal.

```sh
cd ~/Downloads/scala-backend-platform
if [ -x "$(brew --prefix)/opt/openjdk@21/bin/java" ]; then
  export JAVA_HOME="$(brew --prefix)/opt/openjdk@21"
else
  export JAVA_HOME="$(find "$HOME/Library/Caches/Coursier/arc" -path '*zulu21*/bin/java' -print -quit | sed 's,/bin/java$,,')"
fi
export PATH="$JAVA_HOME/bin:$PATH"
java -version
javac -version
```

Confirm both versions start with 21 before proceeding. If the cache has been cleared, install openjdk@21 and repeat the selection.

## 2. Start Colima and configure Testcontainers

Start Colima once. For a new profile, add `--cpu 4 --memory 6 --disk 30`. Leave Kubernetes disabled.

```sh
colima start --runtime docker --kubernetes=false
colima status
source scripts/container-env.sh
docker version
docker compose version
docker buildx version
docker ps
```

Source the helper in every new Docker or test terminal. It selects the Colima socket, sets the Testcontainers socket override to /var/run/docker.sock, forwards mapped ports through 127.0.0.1 and exports CONTAINERS=true. Check the server version with docker version while the VM is running. Optionally run `lazydocker` in another configured terminal.

## 3. Create local credentials once

This generates independent credentials using the defaults in .env.example. It preserves an existing .env. Keep the same database password when reusing a PostgreSQL volume. Load only a trusted local file.

```sh
if [ ! -e .env ]; then
  (
    set -e
    umask 077
    while IFS= read -r line; do
      case "$line" in
        JWT_SECRET_BASE64=) echo "JWT_SECRET_BASE64=$(openssl rand -base64 32)" ;;
        POSTGRES_PASSWORD=|KEYCLOAK_ADMIN_PASSWORD=|PLAY_SECRET_KEY=|OIDC_CLIENT_SECRET=|METRICS_TOKEN=|GRAFANA_PASSWORD=|UPLOAD_SIGNING_KEY=)
          echo "$line$(openssl rand -hex 32)" ;;
        *) printf '%s\n' "$line" ;;
      esac
    done < .env.example > .env
  )
fi
set -a
source .env
set +a
```

Keep .env out of Git. S3 is disabled by default. MAX_DEVICES defaults to five.

## 4. Start the backend

Choose one way to run Play on port 9000.

### Local development with automatic recompilation

```sh
docker compose up -d --wait postgres redis
docker compose exec redis redis-cli ping
docker compose exec postgres pg_isready -U postgres -d platform
sbt "runMain Migrate"
sbt clean compile
sbt run
```

Expect PONG and accepting connections. Leave sbt running. In a second terminal, enter the repository, source scripts/container-env.sh and repeat the three environment-loading lines from section 3.

### Full Compose stack

```sh
docker compose --profile platform config --quiet
docker compose --profile platform up -d --build --wait
docker compose --profile platform ps -a
docker compose logs --tail 50 app
```

The migration container should exit with status 0. The application, database, Redis, Keycloak and monitoring services stay running.

### Optional individual services

Choose only the commands you need. Redis can start alone without .env. The monitoring profile needs the exported METRICS_TOKEN. The default Prometheus target uses the Compose app service.

```sh
docker compose up -d redis
docker compose up -d postgres
docker compose --profile identity up -d keycloak
docker compose --profile monitoring up -d prometheus grafana
docker compose --profile s3mock up -d s3mock
```

| Service | Local address |
|---|---|
| API | http://localhost:9000 |
| PostgreSQL / Redis | localhost:5432 / localhost:6379 |
| Keycloak | http://localhost:8080 |
| Prometheus / Grafana | http://localhost:9090 / http://localhost:3000 |
| Optional Moto emulator | http://127.0.0.1:5001 |

### Check health

```sh
export BASE_URL=http://localhost:9000
export API="$BASE_URL/api/v1"
curl -fsS "$BASE_URL/health" | jq
curl -fsS "$BASE_URL/ready" | jq
```

Expect UP and READY. Readiness checks PostgreSQL. The login tests below also exercise Redis.

## 5. Run automated tests

Stop any local sbt development server before cleaning the same target directory. The suite uses disposable infrastructure independently of Compose. Keep Colima running. No local psql or redis-server executable is required in container mode.

```sh
source scripts/container-env.sh
python3 scripts/route-contracts.py --check
sbt -batch clean compile Test/compile test
```

Check for failed, aborted and canceled tests. The last validated run at e87ee08 passed 18 tests with no cancellations. If local resolver settings interfere, use the repository configuration.

```sh
sbt -batch -Dsbt.override.build.repos=true \
  -Dsbt.repository.config="$PWD/project/repositories" clean compile Test/compile test
```

Run individual suites as needed.

```sh
sbt "testOnly PostgresSpec TokenSpec LimitsSpec"
sbt "testOnly ContainersSpec"
sbt "testOnly UploadSpec S3Spec"
sbt "testOnly WorkersSpec services.JobActorsSpec FlowSpec"
sbt "testOnly RouteContractSpec HealthSpec MetricsSpec"
```

PostgresSpec includes multi-session management, role checks and job processing. ContainersSpec covers Keycloak. S3Spec uses Moto and synthetic credentials. No AWS account is required.

### Coverage and packaging

```sh
sbt clean coverage test coverageReport
open target/scala-2.13/scoverage-report/index.html
```

Read the report before cleaning. For an uninstrumented build, start a new sbt process.

```sh
sbt clean compile Test/compile scalafmtCheckAll stage dist
```

## 6. Test multiple sessions over HTTP

Start the app from section 4. Run this sequence in one shell. The helpers generate a unique test identity and avoid printing tokens. Stop on unexpected HTTP errors. If rate limited, wait for Retry-After.

```sh
export BASE_URL=http://localhost:9000
export API="$BASE_URL/api/v1"
EMAIL="developer-$(openssl rand -hex 8)@example.org"
PASSWORD=$(openssl rand -hex 16)
credentials() {
  jq -nc --arg email "$EMAIL" --arg password "$PASSWORD" \
    '{email:$email,password:$password,displayName:"Developer"}'
}
auth_post() {
  curl -fsS -H 'Content-Type: application/json' --data-binary @- "$API/auth/$1"
}
refresh_body() {
  jq -nc --arg token "$1" '{refreshToken:$token}'
}
profile_status() {
  curl -sS -o /dev/null -w '%{http_code}\n' -H "Authorization: Bearer $1" "$API/me"
}
REGISTER=$(credentials | auth_post register)
TOKEN_1=$(jq -er .accessToken <<< "$REGISTER")
REFRESH_1=$(jq -er .refreshToken <<< "$REGISTER")
curl -fsS -H "Authorization: Bearer $TOKEN_1" "$API/me" | jq
LOGIN=$(credentials | auth_post login)
TOKEN_2=$(jq -er .accessToken <<< "$LOGIN")
REFRESH_2=$(jq -er .refreshToken <<< "$LOGIN")
SESSIONS=$(curl -fsS -H "Authorization: Bearer $TOKEN_2" "$API/sessions")
jq . <<< "$SESSIONS"
```

Registration creates the first session. Login creates the second. Expect two UUIDs with exactly one current flag set to true.

### Revoke the first device from the second

```sh
SESSION_1=$(jq -er '.[] | select(.current == false) | .id' <<< "$SESSIONS")
curl -sS -o /dev/null -w '%{http_code}\n' -X DELETE \
  -H "Authorization: Bearer $TOKEN_2" "$API/sessions/$SESSION_1"
profile_status "$TOKEN_1"
profile_status "$TOKEN_2"
```

Expected statuses in order are 204, 401 and 200.

### Rotate tokens and detect reuse

```sh
ROTATED=$(refresh_body "$REFRESH_2" | auth_post refresh)
NEW_TOKEN=$(jq -er .accessToken <<< "$ROTATED")
NEW_REFRESH=$(jq -er .refreshToken <<< "$ROTATED")
profile_status "$NEW_TOKEN"
profile_status "$TOKEN_2"
```

Expect 200 then 401. The following replay deliberately revokes the replacement session. Expect 401 twice.

```sh
refresh_body "$REFRESH_2" | curl -sS -o /dev/null -w '%{http_code}\n' \
  -H 'Content-Type: application/json' --data-binary @- "$API/auth/refresh"
profile_status "$NEW_TOKEN"
```

### Check eviction and logout

With MAX_DEVICES=5, create six new sessions. The delay respects the default login rate limit. Expect a list length of five, 401 for the oldest token and 200 for the newest.

```sh
for i in 1 2 3 4 5 6; do
  LOGIN=$(credentials | auth_post login) || break
  TOKEN=$(jq -er .accessToken <<< "$LOGIN") || break
  if [ "$i" = 1 ]; then FIRST_TOKEN="$TOKEN"; fi
  sleep 2
done
curl -fsS -H "Authorization: Bearer $TOKEN" "$API/sessions" | jq length
profile_status "$FIRST_TOKEN"
profile_status "$TOKEN"
```

Log out the newest device. Expect 204 and then 401.

```sh
jq -c '{refreshToken}' <<< "$LOGIN" | curl -sS -o /dev/null -w '%{http_code}\n' \
  -H 'Content-Type: application/json' --data-binary @- "$API/auth/logout"
profile_status "$TOKEN"
```

Close the test terminal after use to clear the shell variables.

## 7. Inspect local state

The container images provide their own database clients. List keys and counts without printing token contents.

```sh
docker compose exec redis redis-cli --scan --pattern 'sessions:*'
docker compose exec redis redis-cli --scan --pattern 'devices:*'
docker compose exec redis redis-cli --scan --pattern 'jwt:revoked:*'
docker compose exec redis redis-cli --scan --pattern 'limit:*'
docker compose exec postgres psql -U postgres -d platform
```

At the psql prompt run the following queries on the disposable database.

```sql
\dt
SELECT id, email, display_name FROM users;
SELECT user_id, role FROM user_roles;
SELECT id, owner_id, expires, revoked FROM families;
SELECT id, kind, state, processed, attempts FROM jobs;
\q
```

Replace USER_UUID with the account UUID, keeping the braces in the Redis keys.

```sh
docker compose exec redis redis-cli HLEN 'sessions:{USER_UUID}'
docker compose exec redis redis-cli ZCARD 'devices:{USER_UUID}'
docker compose exec redis redis-cli TTL 'sessions:{USER_UUID}'
```

## 8. Smoke test uploads, jobs and metrics

Run only against a fresh disposable local deployment with the same exported METRICS_TOKEN as the app. The script registers a fixed test@example.org account, so repeating it on the same data may return 409. It exercises the session list, CSV import, export, download, metrics, signed server upload and job submission.

```sh
SMOKE_URL=http://localhost:9000 python3 scripts/smoke.py
```

Expect `smoke passed`. For direct S3 and multipart examples see [S3 transfers](docs/api/s3.md). The Python example there requires Python 3.11+ and requests. The repository smoke script runs with the installed Python 3.9.

## 9. Inspect logs, traces and metrics

For a host process, follow the files in LOG_DIR or the JVM temporary directory. Stop following with Ctrl+C.

```sh
LOG_PATH="${LOG_DIR:-${TMPDIR:-/tmp}/platform-logs}"
tail -f "$LOG_PATH/access.log" "$LOG_PATH/application.log" "$LOG_PATH/error.log"
```

For Compose use the application container.

```sh
docker compose exec app sh -c 'tail -f /tmp/platform-logs/*.log'
```

Send a W3C parent and check that the response traceparent keeps the trace ID with a new span ID. Check X-Request-ID too.

```sh
curl -i -H 'traceparent: 00-1234567890abcdef1234567890abcdef-1234567890abcdef-01' \
  http://localhost:9000/health
curl -fsS -H "Authorization: Bearer $METRICS_TOKEN" http://localhost:9000/metrics | sed -n '1,40p'
```

For Grafana use admin and the generated GRAFANA_PASSWORD. Keep tokens and signed URLs out of copied logs.

## 10. Shut down

Stop sbt with Ctrl+C. The following preserves named data volumes. Stop Colima only when no other workloads need it.

```sh
docker compose --profile platform --profile s3mock down
colima stop
unset DOCKER_HOST TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE TESTCONTAINERS_HOST_OVERRIDE CONTAINERS
```

For daily development, select Java 21, start Colima, source the helper and .env, then repeat the local development commands in section 4. See the [route catalog](docs/api/routes.md), [OpenAPI](docs/api/openapi.yaml) and [system design](docs/architecture/system-design.md).
