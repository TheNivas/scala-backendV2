# Validation report
M01 on Azul Java 21.0.13.1 via Scala CLI cache and sbt launcher 1.10.7. compile, Test/compile, test (2 passed), evicted and standalone Compose 5.8.1 config --quiet passed. Docker CLI and socket absent, no containers started.

M02 — compile, Test:compile and test passed with 3 tests including real PostgreSQL 16.6 via Zonky. Down migration untested.

M03 — compile, Test:compile and test passed, 4 tests including API lifecycle, JWT time and signature checks and concurrent refresh reuse. Full claim matrix pending.

M04 — compile, Test:compile, 4 tests and Compose config passed. State binding, replay and database session revocation covered. Keycloak login, nonce rejection and key rotation integration pending.

M05 — compile, Test:compile and 4 tests passed including default grants and denied promotion. Full role matrix and field errors pending.

M06 — compile, Test:compile and 5 tests passed including 20 concurrent calls and outage on locally compiled Redis 7.4.2. Refill and expiry tests pending.

M07 — compile, Test:compile and 6 tests passed including Akka TestKit resume. Stop and restart tests pending.

M08 — compile, Test:compile and 6 tests passed including 100000-row import and export, claim race, cancellation, idempotency and stale finalization. Crash recovery and load profiling pending.

M09 — compile, Test:compile and 7 tests passed including closed, open, half-open and recovery transitions.

M10 scoverage 2.3.1 reported 50.84% statement and 33.68% branch coverage with eight passing suites and one Docker-gated cancellation. This is an intermediate measurement. The Testcontainers check requires CONTAINERS=true and Docker. No k6 results were collected.

M10 — Formatting, compile and Test:compile passed. 8 tests passed including lease recovery, 1 Docker suite canceled. Coverage reported separately. Load run pending.

M11 — compile, Test:compile, 9 tests passed including metrics authorization. Docker suite canceled. Live trace export, DB pool metrics and dashboard validation pending.

M12 — Workflow YAML parsed. Local scalafmtCheckAll, compile, Test:compile, 9 tests and dist passed. 1 Docker cancellation. GitHub runner and Trivy scans unverified.

## Local workload
Before dependency remediation, k6 2.4.0 on a 16 GiB Apple M5 macOS arm64 host, staged Java 21.0.13.1 process, temporary PostgreSQL 16.6 and Redis 7.4.2 over loopback. Docker pulls/builds were also active. Four iterations with two virtual users each submitted one 100,000-row import and one export, polled at one second intervals and downloaded the result. All 24 checks passed. No HTTP failures in 32 requests at 3.0659 requests/s. Mixed HTTP duration p50 10.08 ms, p95 968.59 ms and p99 1 s. Import-through-download p50 5.02 s, p95 5.05 s and p99 5.06 s. Largest one-second RSS sample for the server was 372496 KiB. No heap profile. The sample is too small for reliable tail estimates or capacity planning.

## Final rechecks
Earlier entries describe each checkpoint and include blockers subsequently resolved. Docker Desktop 29.10.2 became available. Play's CSRF filter rejected the initial CSV smoke upload. Job and role mutations now require bearer credentials and explicitly bypass the cookie CSRF filter. Browser logout retains exact Origin verification. The staged distribution migrated a fresh PostgreSQL instance, started on loopback and passed liveness, readiness, registration, profile lookup, CSV import, export, escaped download and protected metrics. Processes were stopped after each run.

The Docker API negotiation fix enabled Testcontainers. The first form submission returned HTTP 400 with Java CookieManager. The fixture now sends the Keycloak page cookies back to the same authority. Real Keycloak login, callback, replay rejection, browser profile and Origin-protected logout passed. Signed invalid claims, cross-owner denial, role grants and revocation, Redis TTL and refill and stale lease rejection also passed. Initial Docker build failed at repo1.maven.org. Both images built after selecting repo.maven.apache.org. Kubeconform 0.8.0 strict validation reported 7 valid resources, zero errors and zero skipped. GitHub Actions, actual Kubernetes rollout and OpenTelemetry export remain unverified.

Final Java 21 sbt command with CONTAINERS=true and Docker host selected from the desktop context

```sh
sbt clean coverage test coverageReport coverageOff clean compile Test/compile test scalafmtCheckAll evicted dependencyTree stage dist
```

Exit 0 via sbt-launch 1.10.7. Both test runs passed 11 tests with zero failures and zero cancellations. Statement coverage 67.00%, branch coverage 48.82%. The second clean removes generated coverage HTML. Warnings included feature imports, generated route matching and the unset package maintainer.

Compose profile platform config --quiet and build passed. Initial container startup returned exit 126 because the launcher lacked execute permission for UID 10001. After the Dockerfile permission correction, a fresh compose up -d --wait passed. The migration exited successfully. The running app used UID and GID 10001. scripts/smoke.py passed against the containers. Keycloak login redirected with 303, Grafana reported database ok and Prometheus reported the platform target up. pg_dump and pg_restore into a disposable database preserved both completed two-row jobs. Executing all five down scripts in reverse order on the restored database left only play_evolutions.

Swagger Parser 12.1.0 validated OpenAPI 3.0.3 with 20 paths. Mermaid CLI rendered all seven diagrams under docs/images. The isolated Docker smoke project was taken down with its test-only volumes after validation.

## Image and export review
Initial Trivy scan found 14 high Java dependency entries. After the changes in docs/adr/002-image-dependencies.md the complete sbt gates above passed again with identical coverage and test counts. Fresh Compose build and smoke checks passed and Prometheus reported up. The second isolated test deployment was removed. Trivy 0.77.0 reported zero HIGH or CRITICAL entries for Ubuntu and Java in local application image sha256:7fd44b3adc017cea07088ca47581ad2edc5ce8da2403ce17eb2f234fd2f022cc. The scan does not cover third-party Compose service images or lower severity findings. Generated CycloneDX inventory and image scan JSON are stored alongside the external final checkpoint. Gitleaks 8.30.1 reported no leaks in the initial 12 commits and staged M13 review.

Release packaging follow-up after e066ae9. Native Packager included the ignored historical README in the first local dist output. No such file appeared in the 13 source snapshots. Added a Universal mapping exclusion. Reran clean compile Test/compile test scalafmtCheckAll stage dist with containers enabled. Exit 0 with 11 passing tests and no cancellations. unzip -tq passed, only README.md matched the distribution README and secret filename check. The excluded local file was absent from stage.

## Signed uploads and route review
Ran sbt scalafmtAll clean compile Test/compile test scalafmtCheckAll stage dist with CONTAINERS=true on Java 21. All 13 tests passed with no cancellations. Feature and unset maintainer warnings remain. UploadSpec exercised HTTP with a 33 MiB file, byte digest verification, invalid size, owner scope, signature tampering, expiry, concurrent single use, checksum failure, reservation budgets, download and CSV job submission. RouteContractSpec matched 26 operations across 23 paths. Swagger Parser validated the OpenAPI document. Mermaid CLI rendered five additional SVGs.

The initial presign test exposed Play CSRF rejection for bearer-authenticated POST. Explicitly tagged bearer-only presign and import and signed PUT routes, retaining browser logout Origin checks. Compose profile platform built and started from scratch, ran evolution 6 and passed scripts/smoke.py including legacy CSV and signed uploads. Anonymous presign returned 401. Executed evolution 6 down SQL inside a rolled-back transaction against the disposable PostgreSQL instance. Trivy reported no HIGH or CRITICAL Ubuntu or Java findings for application image sha256:afc5cd8be9ead310b370331391b59ec0bc32988d4c612f875b61742ee6c3fe3e. Removed the isolated test services and volumes. The previous coverage and k6 values describe earlier code. No 1 GiB benchmark or direct object-store test was run.

## S3 and Colima checkpoint

- Verified Colima on macOS ARM64 with Docker Engine 29.5.2, Compose 5.8.1 and Buildx 0.39.1. Kubernetes stayed disabled. Verified Redis-only startup without an env file and PONG, then added the Moto service independently.
- Java 21 sbt scalafmtAll, clean, compile, Test/compile, test, scalafmtCheckAll, stage and dist passed. All 14 tests passed with zero canceled. Testcontainers used the Colima socket and Ryuk. PostgreSQL, Redis, Keycloak and Moto ran in containers. The native PostgreSQL suite also ran.
- S3Spec exercised Play HTTP with PostgreSQL and Moto, including direct and signed PUTs, wrong checksum, mixed multipart, missing parts, ownership, abort, repeated completion, download and import. RouteContractSpec compared mounted methods and paths with OpenAPI.
- Built app and migration images. The isolated platform profile passed scripts/smoke.py. Keycloak discovery returned 200, Grafana reported its database healthy and Prometheus reported the platform target up. The distribution ZIP passed unzip integrity checks. Stage and dist included only the public README variant.
- No live AWS account, separate native Linux host, Kubernetes cluster or large-file performance measurement was used. Previous coverage numbers apply to their respective checkpoints.

## Platform refactor and API devices

- Java 21, Scala 2.13.18, Play 2.9.12, Akka 2.6.21 and sbt-scoverage 2.4.5. The original compiler failed SIP-51 for the newer scala-library. The previous coverage plugin lacked the required compiler artifact. See the [runtime decision](adr/001-runtime.md).
- Colima Docker on macOS ARM64 with Kubernetes disabled. Clean compile, Test/compile, test, scalafmtCheckAll, evicted, dependencyTree, stage and dist passed. 18 tests succeeded, zero failed and zero canceled. Repeated with clean coverage test coverageReport. 18 passed again with 74.31% statement and 60.75% branch coverage. Ran coverageOff and clean before the final compilation and packaging.
- Verified all 35 route operations with RouteContractSpec and python3 scripts/route-contracts.py --check. The suite includes PostgreSQL-backed roles and 100,000-row processing, Redis device isolation and eviction, JWT replacement, Keycloak, S3 via Moto, actor admission, duplicate dispatch, idle passivation, trace extraction and MDC restoration.
- Built and ran the platform profile twice. Smoke passed on both builds. The final smoke checks the session list. Separate live HTTP checks revoked one of two sessions, observed 401 on the revoked access and refresh credentials and successful profile access on the surviving device. Stopping the disposable Redis container produced 503 and a trace-correlated error entry. Verified access.log, application.log and error.log in the application container. Removed disposable volumes and stopped Colima.
- Packaging emitted a maintainer warning and Scala feature warnings. No production deployment, GitHub Actions execution, external trace export, AWS validation, native Linux-host run or new performance measurement. The session registry assumes one Redis primary. Upgrade requires reauthentication and review of customized role permissions.

## Java 25 LTS migration

- Homebrew OpenJDK 25.0.5.1 on macOS ARM64. Verified java, javac, the Scala launcher and sbt 1.10.7. Clean compilation, Test/compile, test, scalafmtCheckAll, stage and dist passed. All 18 tests passed with zero canceled. The ZIP passed integrity checks and included only the public README variant.
- Built both Docker stages and ran the isolated platform profile with Kubernetes disabled. Verified Temurin 25.0.5.1 in the running application container. Migration and scripts/smoke.py passed. Removed the disposable stack and stopped Colima.
- GitHub Actions configuration now selects 25. No hosted workflow or new coverage run was executed for this migration. Java 27 remains installed separately.

## Trivy configuration regression

[Platform run 50480670624](https://github.com/TheNivas/scala-backendV2/actions/runs/50480670624) failed at the filesystem check on 6625048. Local Trivy 0.77.0 reproduced two KSV-0014 findings and one KSV-0118 in the original Kubernetes template. The revised template passed trivy config and the repository filesystem scan with secret, misconfig and vuln scanners at HIGH,CRITICAL and exit code 1 on findings. No ignore rules or threshold changes were used.

An isolated Colima Compose override applied read-only roots, UID/GID 10001, dropped capabilities, no-new-privileges and writable /tmp to both processes. Docker inspection confirmed the migration exited 0 and the API ran as expected. The HTTP smoke suite passed. Kubernetes remained disabled. The actual cluster and a hosted rerun remain unverified.

Trivy image scanning of the local ARM64 build also exited 0 at HIGH,CRITICAL. The Ubuntu 22.04 and JAR result sets both reported zero findings at those severities.
