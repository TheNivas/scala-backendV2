# Scala backend platform — Codex reconstruction and implementation plan

Act as a principal Scala backend engineer, security engineer and DevOps engineer. Build a functional production-oriented modular monolith, not a toy demo. The original source and Git history were not recovered. README.recovered.md is the original architectural documentation; treat all implementation claims as unverified. If an actual source checkout is supplied, audit and preserve it instead of rebuilding unnecessarily.

## Execution protocol
Inspect files, git status/log, Java, sbt, Docker and network availability. Initialize Git only if absent. Record baseline and blockers in docs/repository-audit.md. Work milestone by milestone without waiting for routine confirmation. Run compile, Test/compile, relevant tests and git diff --check before commits. Distinguish implemented from validated. Keep docs/milestones.md, README.md, CHANGELOG.md and ADRs current. Never fabricate historical commits. Do not overwrite unrelated changes or push remotely. If blocked, record exact commands and errors and continue independent work.

## Stack and boundaries
Baseline Scala 2.13.16, Java 21, sbt 1.10.7, Play 2.9.6, Akka actor/stream 2.6.20, PostgreSQL 16, Slick 3.6.x, Play Slick 5.4.0 (verify compatibility), HikariCP, Play Evolutions, Redis 7, Keycloak 26.1, Nimbus JOSE JWT, BCrypt, Guice, ScalaTest, Akka TestKit, Stream TestKit, Testcontainers, Prometheus, Grafana, OpenTelemetry, Logback, OpenAPI 3, Docker Compose, GitHub Actions, future Kubernetes. Verify dependency resolution and security; Akka 2.6 is an older baseline requiring maintenance/licensing review. Do not silently migrate to Pekko. Isolate actor dependencies.

Controllers -> authentication/authorization actions -> services -> repository contracts -> Slick DAO -> PostgreSQL. Services may dispatch asynchronous jobs to supervised actors and bounded streams. Redis is distributed rate-limit authority. PostgreSQL is job/session authority. Keep domain types independent of HTTP and Slick. Dedicated dispatchers for blocking work; no blocking on default actor dispatcher. Use typed errors, constructor DI, immutable messages, bounded queues and explicit configuration.

## Milestones and acceptance criteria

### M01 — Scaffold
Create Play/sbt project, application.conf, routes, Guice, .env.example, .gitignore, Docker Compose PostgreSQL/Redis/Keycloak, health and readiness endpoints, graceful shutdown. Separate dev/prod configuration. Validate compose and compile/start. Commit `chore: initialize Play backend project scaffold`.

### M02 — Persistence
Implement UUID user model, typed repository contracts, Slick tables/DAO, HikariCP, reversible Evolutions, normalized email and unique index, UTC timestamps, transactions, pagination, foreign keys and readiness SELECT 1. Migrations controlled once per deployment, not every replica. Test against real PostgreSQL, not H2. Commit `feat: add PostgreSQL and Slick persistence`.

### M03 — API authentication
Registration/login/refresh/logout/me endpoints under consistent API version. BCrypt on dedicated dispatcher; validate password length and input. Short-lived JWT access tokens with explicit algorithm, issuer, audience, subject, exp, nbf and token type validation. Secure configurable signing keys; document rotation. Opaque random refresh tokens stored hashed, expiration, transactional rotation, single-use, token family reuse detection and revocation. Concurrent refresh must be safe; revocation must commit even when response is an error. Distinguish service accounts/client credentials from first-party user login. Never log tokens/passwords. Test invalid claims, races, reuse and revocation. Commit `feat: implement JWT and rotating refresh tokens`.

### M04 — Browser OIDC
Keycloak discovery, authorization code + PKCE S256, state/nonce, expiring browser-bound login transaction, code exchange, JWKS caching and rotation, issuer/audience/azp/signature/expiry validation. Stable issuer+subject identity; no automatic account linking by email. ID token authenticates only, not API authorization. Opaque server-side session IDs hashed in PostgreSQL, expiry/revocation, HttpOnly Secure host-only SameSite cookies, CSRF, session fixation/open redirect prevention. Routes /auth/oidc/login, callback, me, logout. Local realm import; persistent Keycloak PostgreSQL in production. Test invalid state/nonce/session and end-to-end OIDC. Commit `feat: add Keycloak OIDC browser sessions`.

### M05 — RBAC/security
Users, roles, permissions, user_roles, role_permissions; user/admin/operator/auditor roles. Permission-based deny-by-default authorization, ownership checks, audited role administration, secure admin bootstrap. Prevent privilege escalation and IDOR. CORS, allowed hosts/origins, CSRF, request limits, security headers, trusted proxy configuration. Test access matrix and escalation. Commit `feat: add database-backed RBAC and security controls`.

### M06 — Redis rate limiting
Atomic Lua token bucket using Redis time, capacity/refill/cost/TTL configurable. IP limits before anonymous auth, identity/client limits after authentication, endpoint-specific policies. 429 and Retry-After; fail closed for sensitive endpoints, document other policies. No unbounded local fallback. Test concurrency, refill, expiry, outage, multiple instances. Commit `feat: implement distributed Redis rate limiting`.

### M07 — Akka actors
Supervised worker pool, immutable protocol, round-robin routing, bounded mailbox/concurrency, one-for-one supervision, restart/resume/stop semantics, DeathWatch, ask timeout, safe pipeTo callbacks, graceful shutdown. Replaceable WorkHandler with meaningful sample. Actor restart does not replay failed message; application retry separate. Test with Akka TestKit. Commit `feat: add supervised Akka worker pool`.

### M08 — Durable Akka Streams jobs
Implement streaming CSV import/export for 100k+ rows without loading whole input. Domain states QUEUED/RUNNING/COMPLETED/FAILED/CANCELLED and legal transitions. PostgreSQL jobs schema with owner/type/input reference, counts, attempts, timestamps, worker lease, heartbeat, fencing token, retry eligibility, idempotency key and constraints/indexes. Atomic claims via FOR UPDATE SKIP LOCKED or equivalent. Multi-instance safe lease recovery; stale worker cannot finalize reclaimed job. At-least-once processing with idempotent writes/checkpoints, not unsupported exactly-once claims. Stream Source/Flow/Sink, bounded buffers, mapAsync or unordered where safe, groupedWithin batching, configurable concurrency, progress persisted periodically. Cancellation persisted and observed across instances; KillSwitch local termination; resolve completion race; committed effects may remain. Bounded transient retries with jitter; permanent errors fail. Validate file sizes/records, prevent path traversal and SSRF, clean temp files, protect CSV exports against formula injection. APIs POST /api/v1/jobs (202 + Location), GET list/id/progress/errors, POST cancel/retry; ownership/RBAC, pagination. Test backpressure, large inputs, concurrent claims, cancellation, recovery, idempotency, lease fencing. Commit `feat: implement durable background jobs with Akka Streams`.

### M09 — Resilience
Dependency-specific Akka CircuitBreaker, explicit timeouts, bulkheads, bounded retries with exponential backoff and jitter, graceful degradation, coordinated shutdown. Retry only transient and idempotent operations; avoid retry multiplication. Future timeout does not cancel underlying work. Test closed/open/half-open and recovery. Commit `feat: add circuit breakers and bounded resilience policies`.

### M10 — Tests
ScalaTest unit/domain/security tests; real PostgreSQL/Redis Testcontainers; Keycloak integration; Play HTTP tests; Akka actor/stream tests. Cover token races, authorization, migrations, rate-limit concurrency, job claim/recovery/cancellation, failure paths. Deterministic clocks and fixtures, avoid sleep-based flaky tests. Coverage via compatible scoverage. Gatling or k6 scenarios for authenticated traffic, job submissions, 100k-row import/export; record real p50/p95/p99, throughput, errors, memory and test environment only if measured. Commit `test: add comprehensive unit integration and concurrency tests`.

### M11 — Observability
Structured logs with request/trace/job IDs, safe error info and duration. Prometheus metrics for HTTP latency/errors, auth failures, Redis, DB pool, actors, job backlog/duration/records, circuit breakers, JVM. Avoid high-cardinality labels (IDs/raw URLs). Grafana provisioned dashboards, alert rules, OpenTelemetry tracing, protected metrics. Troubleshooting runbooks. Commit `feat: add logging metrics tracing and dashboards`.

### M12 — CI/CD
GitHub Actions PR/push CI: pinned actions, minimal permissions, Java/sbt cache, formatting/static analysis, compile, unit/integration tests, coverage, package, Docker build. Security scanning for secrets/dependencies/images, SBOM, documented exceptions. Tag releases with immutable image tags and provenance; GHCR optional only with authorization. No fake deployments. Commit `ci: implement build test security and release workflows`.

### M13 — Deployment
Multi-stage non-root Dockerfile, minimal runtime, configurable JVM memory, health checks and graceful shutdown. Compose application/PostgreSQL/Redis/Keycloak/Prometheus/Grafana/optional OTel collector. Persistent volumes, restricted ports, secrets, migration job, backup/restore. Stop claiming jobs during shutdown; finish or safely relinquish leases. Kubernetes example Deployment/Service/ConfigMap/Secret refs/probes/resources/HPA/PDB/NetworkPolicy/migration Job; do not claim tested unless tested. Commit `build: finalize deployment and Kubernetes readiness`.

## Cross-cutting deliverables
Use RFC 9457-style problem details with request ID and field errors; correct 400/401/403/404/409/413/422/429/500/503 codes, no internal stack traces. OpenAPI spec matching actual routes and curl/Postman examples. README with purpose, exact resolved stack, architecture, setup, environment variables, migrations, auth, RBAC, rate limiting, actors, streams, jobs, resilience, observability, testing, CI/CD, deployment and known limitations. Mermaid system/component/sequence/ER/job state/circuit breaker/CI diagrams; export SVG when tooling permits. No fake screenshots. Add SECURITY.md, CONTRIBUTING.md, AGENTS.md, CHANGELOG.md, docs/adr, docs/architecture, docs/operations, docs/api/openapi.yaml, docs/validation-report.md. Do not choose a license without owner approval.

## Final gates and delivery
Run applicable sbt clean compile, Test/compile, test, scalafmtCheckAll, evicted, dependencyTree, coverage test coverageReport, dist; configure plugins first. Run docker compose config/build/up, health/readiness and real smoke tests. Review secrets, vulnerabilities and git diff --check. Document exit status and blockers. Keep each milestone commit separate. Produce source ZIP and Git bundle only after reviewing tracked files for secrets; verify archive and bundle. Report actual tests, coverage, risks, exact versions, commands and Git log. Do not label unvalidated code production-ready.

Start now with repository inspection and M01 reconstruction if no source exists. Do not merely output a plan.
