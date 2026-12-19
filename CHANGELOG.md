# Changes
- M01 added the Play server, probes and local service definitions.
- M02 PostgreSQL 16 uses Play Slick 5.4.0 with HikariCP and PostgreSQL JDBC 42.7.7. Run MIGRATE=true sbt run once on a trusted development host, then stop and restart without MIGRATE. Keep migrations off on replicas. Set DATABASE_URL, DATABASE_USER and DATABASE_PASSWORD to override local settings. Readiness runs SELECT 1.
- M03 Generate JWT_SECRET_BASE64 with openssl rand -base64 32. Coordinate replacement across replicas, which invalidates outstanding access JWTs. Revoke families separately for compromised accounts. POST JSON email and password to /api/v1/auth/login or add displayName for /api/v1/auth/register. Send accessToken as Bearer to GET /api/v1/me. POST refreshToken to /api/v1/auth/refresh or /logout under the same prefix. Access lifetime is ten minutes, family lifetime thirty days. First-party accounts only. Service clients require a separate client credentials flow.
- M04 Set OIDC_CLIENT_SECRET before first Keycloak startup. Create a user in the platform realm via the local admin console. Visit /auth/oidc/login then /auth/oidc/me. POST /auth/oidc/logout with matching Origin ends the local session only. Configure HTTPS OIDC_ISSUER and BROWSER_ORIGIN in production and use a managed Keycloak database.
- M05 Bootstrap one independently verified account via scripts/bootstrap.sql as database operator. Admins PUT or DELETE /api/v1/users/{uuid}/roles/{admin|operator|auditor} for other accounts. Grants and revocations write account_events. Default deny for cross-origin access, no trusted proxy addresses.
- M06 Redis 7 is required for API traffic. Set REDIS_URI for the application and REDIS_SERVER to a local redis-server executable for tests. Auth uses IP buckets and API traffic uses verified subject or IP. Both fail closed. Tune limits in application.conf.
- M07 Four supervised workers validate restricted CSV records. Bounded mailboxes drop overflow, callers time out after three seconds. Resume invalid input, restart unexpected exceptions, replace stopped children. Failed messages are never automatically replayed.
- M08 PostgreSQL owns jobs, upload chunks and processed rows. Akka Streams batches at most 500 rows per transaction. At-least-once recovery uses fenced writes.
- M09 See docs/architecture/resilience.md for breaker thresholds, retries and timeout behavior.
- M10 See docs/operations/testing.md for integration, coverage and load commands.
- M11 See docs/operations/telemetry.md for Prometheus, Grafana and OpenTelemetry agent setup.
- M12 GitHub Actions validates main, pull requests and version tags. See docs/architecture/ci.md for the offline release process.
- M13 added non-root packaging, migration entry point, full local Compose, Kubernetes examples, OpenAPI contracts and rendered diagrams. Fixed CSRF handling for bearer routes and launcher permissions during end-to-end validation.
- Release review excluded the historical README and environment or key files from Universal packaging.
- Split Play routes by responsibility and expanded the OpenAPI contracts. Added a signed, single-use, server-backed PUT flow, owner-only file retrieval and idempotent CSV import. Removed the undocumented /jobs/{id}/detail alias. The canonical GET /api/v1/jobs/{id} remains available.

## S3 and Colima

Added optional S3 uploads, signed single and multipart PUTs, server-proxied parts, publication checks, migration 7 and storage-aware downloads and imports. Added selective Compose profiles, Colima shell configuration, Moto integration tests and API documentation.

## Platform refactor and API device sessions

- Upgraded Play to 2.9.12 and Scala to 2.13.18. Kept Akka at 2.6.21. Updated the coverage plugin to support the compiler.
- Added typed privilege checks over a static catalog, lifted role queries, upload ownership checks, typed DTOs and inline OpenAPI contracts.
- Added capped Redis device sessions and list/revoke operations. This upgrade requires a new first-party login.
- Added per-job actors, bounded claim admission, parallel fenced upserts, ordered progress updates, W3C tracing and rolling access, application and error logs.

## Java 25 LTS

Switched .java-version, the CI JDK and both Temurin container stages to Java 25. Updated local setup and testing instructions. Java 27 can remain installed alongside the project JDK.
