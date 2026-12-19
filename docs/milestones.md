# Milestone acceptance tracker

Checkpoint results below are historical. See docs/validation-report.md for final reruns and resolved blockers. Each sibling .commit file records its corresponding full commit ID.

## M01 — Scaffold (1a260cb)

Implemented. Compose runtime pending Docker Engine. See external M01 commit record.
Create Play/sbt project, application.conf, routes, Guice, .env.example, .gitignore, Docker Compose PostgreSQL/Redis/Keycloak, health and readiness endpoints, graceful shutdown. Separate dev/prod configuration. Validate compose and compile/start.

## M02 — Persistence (c9df80c)

compile, Test:compile and test passed with 3 tests including real PostgreSQL 16.6 via Zonky. Down migration untested.
Implement UUID user model, typed repository contracts, Slick tables/DAO, HikariCP, reversible Evolutions, normalized email and unique index, UTC timestamps, transactions, pagination, foreign keys and readiness SELECT 1. Migrations controlled once per deployment, not every replica. Test against real PostgreSQL, not H2.

## M03 — API authentication (2d6f517)

compile, Test:compile and test passed, 4 tests including API lifecycle, JWT time and signature checks and concurrent refresh reuse. Full claim matrix pending.
Registration/login/refresh/logout/me endpoints under consistent API version. BCrypt on dedicated dispatcher; validate password length and input. Short-lived JWT access tokens with explicit algorithm, issuer, audience, subject, exp, nbf and token type validation. Secure configurable signing keys; document rotation. Opaque random refresh tokens stored hashed, expiration, transactional rotation, single-use, token family reuse detection and revocation. Concurrent refresh must be safe; revocation must commit even when response is an error. Distinguish service accounts/client credentials from first-party user login. Never log tokens/passwords. Test invalid claims, races, reuse and revocation.

## M04 — Browser OIDC (074ee2d)

compile, Test:compile, 4 tests and Compose config passed. State binding, replay and database session revocation covered. Keycloak login, nonce rejection and key rotation integration pending.
Keycloak discovery, authorization code + PKCE S256, state/nonce, expiring browser-bound login transaction, code exchange, JWKS caching and rotation, issuer/audience/azp/signature/expiry validation. Stable issuer+subject identity; no automatic account linking by email. ID token authenticates only, not API authorization. Opaque server-side session IDs hashed in PostgreSQL, expiry/revocation, HttpOnly Secure host-only SameSite cookies, CSRF, session fixation/open redirect prevention. Routes /auth/oidc/login, callback, me, logout. Local realm import; persistent Keycloak PostgreSQL in production. Test invalid state/nonce/session and end-to-end OIDC.

## M05 — RBAC/security (bc9466b)

compile, Test:compile and 4 tests passed including default grants and denied promotion. Full role matrix and field errors pending.
Users, roles, permissions, user_roles, role_permissions; user/admin/operator/auditor roles. Permission-based deny-by-default authorization, ownership checks, audited role administration, secure admin bootstrap. Prevent privilege escalation and IDOR. CORS, allowed hosts/origins, CSRF, request limits, security headers, trusted proxy configuration. Test access matrix and escalation.

## M06 — Redis rate limiting (32a23d0)

compile, Test:compile and 5 tests passed including 20 concurrent calls and outage on locally compiled Redis 7.4.2. Refill and expiry tests pending.
Atomic Lua token bucket using Redis time, capacity/refill/cost/TTL configurable. IP limits before anonymous auth, identity/client limits after authentication, endpoint-specific policies. 429 and Retry-After; fail closed for sensitive endpoints, document other policies. No unbounded local fallback. Test concurrency, refill, expiry, outage, multiple instances.

## M07 — Akka actors (116bf32)

compile, Test:compile and 6 tests passed including Akka TestKit resume. Stop and restart tests pending.
Supervised worker pool, immutable protocol, round-robin routing, bounded mailbox/concurrency, one-for-one supervision, restart/resume/stop semantics, DeathWatch, ask timeout, safe pipeTo callbacks, graceful shutdown. Replaceable WorkHandler with meaningful sample. Actor restart does not replay failed message; application retry separate. Test with Akka TestKit.

## M08 — Durable Akka Streams jobs (d8bda66)

compile, Test:compile and 6 tests passed including 100000-row import and export, claim race, cancellation, idempotency and stale finalization. Crash recovery and load profiling pending.
Implement streaming CSV import/export for 100k+ rows without loading whole input. Domain states QUEUED/RUNNING/COMPLETED/FAILED/CANCELLED and legal transitions. PostgreSQL jobs schema with owner/type/input reference, counts, attempts, timestamps, worker lease, heartbeat, fencing token, retry eligibility, idempotency key and constraints/indexes. Atomic claims via FOR UPDATE SKIP LOCKED or equivalent. Multi-instance safe lease recovery; stale worker cannot finalize reclaimed job. At-least-once processing with idempotent writes/checkpoints, not unsupported exactly-once claims. Stream Source/Flow/Sink, bounded buffers, mapAsync or unordered where safe, groupedWithin batching, configurable concurrency, progress persisted periodically. Cancellation persisted and observed across instances; KillSwitch local termination; resolve completion race; committed effects may remain. Bounded transient retries with jitter; permanent errors fail. Validate file sizes/records, prevent path traversal and SSRF, clean temp files, protect CSV exports against formula injection. APIs POST /api/v1/jobs (202 + Location), GET list/id/progress/errors, POST cancel/retry; ownership/RBAC, pagination. Test backpressure, large inputs, concurrent claims, cancellation, recovery, idempotency, lease fencing.

## M09 — Resilience (b01d683)

compile, Test:compile and 7 tests passed including closed, open, half-open and recovery transitions.
Dependency-specific Akka CircuitBreaker, explicit timeouts, bulkheads, bounded retries with exponential backoff and jitter, graceful degradation, coordinated shutdown. Retry only transient and idempotent operations; avoid retry multiplication. Future timeout does not cancel underlying work. Test closed/open/half-open and recovery.

## M10 — Tests (71dc675)

Formatting, compile and Test:compile passed. 8 tests passed including lease recovery, 1 Docker suite canceled. Coverage reported separately. Load run pending.
ScalaTest unit/domain/security tests; real PostgreSQL/Redis Testcontainers; Keycloak integration; Play HTTP tests; Akka actor/stream tests. Cover token races, authorization, migrations, rate-limit concurrency, job claim/recovery/cancellation, failure paths. Deterministic clocks and fixtures, avoid sleep-based flaky tests. Coverage via compatible scoverage. Gatling or k6 scenarios for authenticated traffic, job submissions, 100k-row import/export; record real p50/p95/p99, throughput, errors, memory and test environment only if measured.

## M11 — Observability (a6be257)

compile, Test:compile, 9 tests passed including metrics authorization. Docker suite canceled. Live trace export, DB pool metrics and dashboard validation pending.
Structured logs with request/trace/job IDs, safe error info and duration. Prometheus metrics for HTTP latency/errors, auth failures, Redis, DB pool, actors, job backlog/duration/records, circuit breakers, JVM. Avoid high-cardinality labels (IDs/raw URLs). Grafana provisioned dashboards, alert rules, OpenTelemetry tracing, protected metrics. Troubleshooting runbooks.

## M12 — CI/CD (c83f451)

Workflow YAML parsed. Local scalafmtCheckAll, compile, Test:compile, 9 tests and dist passed. 1 Docker cancellation. GitHub runner and Trivy scans unverified.
GitHub Actions PR/push CI: pinned actions, minimal permissions, Java/sbt cache, formatting/static analysis, compile, unit/integration tests, coverage, package, Docker build. Security scanning for secrets/dependencies/images, SBOM, documented exceptions. Tag releases with immutable image tags and provenance; GHCR optional only with authorization. No fake deployments.

## M13 — Deployment
Local Compose build, migration, smoke, backup and restore passed. Kubernetes schema validation passed. Cluster runtime untested.
Multi-stage non-root Dockerfile, minimal runtime, configurable JVM memory, health checks and graceful shutdown. Compose application/PostgreSQL/Redis/Keycloak/Prometheus/Grafana/optional OTel collector. Persistent volumes, restricted ports, secrets, migration job, backup/restore. Stop claiming jobs during shutdown; finish or safely relinquish leases. Kubernetes example Deployment/Service/ConfigMap/Secret refs/probes/resources/HPA/PDB/NetworkPolicy/migration Job; do not claim tested unless tested.

### Final acceptance review
- M01–M04 now have Docker infrastructure, migration reversal, signed invalid JWT claims and real browser-flow integration evidence. JWKS rollover and deliberate nonce mismatch remain untested.
- M05–M09 also cover cross-account authorization, grant/revoke checks, Redis TTL and refill, fenced reclamation and 100,000-row processing. More supervisor restart and failure-injection cases are needed.
- M10–M12 now have container, coverage, k6 and live monitoring evidence in docs/validation-report.md. Hosted CI execution, trace propagation and full pool instrumentation remain open.
- M13 uses the sibling full commit record to avoid a self-referential Git hash. No remote publication or cluster deployment was performed.

Final image dependency remediation and repeat verification passed on the local arm64 host. See docs/adr/002-image-dependencies.md. GitHub runner and real cluster gates remain open.

M13 e066ae9. Release packaging follow-up recorded separately as FINAL to retain the original milestone checkpoints.

## Post-M13 — Signed upload API and contract review
Added modular routing, explicit endpoint contracts, evolution 6, server-side upload storage, single-use PUT grants and CSV job linking. The UPLOADS checkpoint records the full hash in the sibling .commit file. Docker-enabled compilation and 13 tests passed. Compose smoke and transactional reverse SQL validation passed. See docs/code-review.md for residual risks. S3 remains deferred.

## S3 and portable container follow-up

Implemented direct proxy, presigned single PUT, mixed multipart transfers, completion, abort, cleanup and shared downloads/imports. Added evolution 7, route contracts, local Moto and selective Compose profiles. Java 21 compile, test compilation, 14 tests with zero cancellations, formatting, stage, dist and Colima Compose smoke passed. AWS staging and independent Linux-host validation remain open. The sibling platform-artifacts/S3-*.commit records the full checkpoint hash.

## Platform follow-up after 5f81a2c

Implemented hybrid Slick persistence, the Role and Privilege catalog, composable authentication and authorization checks, storage-key ownership validation, typed JSON bodies, 35 inline YAML operation blocks, per-job supervision, claim admission, parallel batch upserts with ordered progress, Redis device sessions, W3C context and rolling logs. See docs/validation-report.md for version selection and measured gates. 18 tests passed on Colima in both clean and instrumented runs. Compose smoke including GET /api/v1/sessions passed. Recovery artifacts use the sibling platform-artifacts/Platform-*.commit record and matching ZIP and bundle. Live exporter, AWS, Kubernetes and standalone Linux-host checks remain open.

## Java 25 LTS migration

Adopted Java 25 in local setup, Docker and CI. Retained Java 27 separately. Verified 18 tests, packaging and a fresh Colima smoke run on Java 25. GitHub-hosted execution remains unverified. See the sibling platform-artifacts/JDK25-*.commit record for the full commit ID.
