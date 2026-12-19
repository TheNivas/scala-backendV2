# Agent instructions
Read IMPLEMENTATION_PLAN.md and README.recovered.md before making changes. The recovered README is historical design evidence, not proof of implementation. Inspect actual files and Git history. Reconstruct missing milestones from M01 onward; do not assume M01–M07 exist. Work sequentially, run tests, document actual results and commit each coherent milestone. Continue automatically while feasible. Never fabricate commits, tests or benchmarks. Preserve unrelated changes. Never push or deploy without authorization. Keep secrets out of Git. Maintain README.md and docs/milestones.md. Use idiomatic Scala 2.13, nonblocking Futures, typed domain errors, immutable messages and bounded concurrency. No Await in application code, unsafe Option.get or blocking on actor dispatchers.

Resume from git log and docs/milestones.md. If README.recovered.md is absent in an export, consult docs/repository-audit.md and IMPLEMENTATION_PLAN.md. Export reviewed commits with scripts/snapshot.sh MNN after each milestone.

M02 — compile, Test:compile and test passed with 3 tests including real PostgreSQL 16.6 via Zonky. Down migration untested.

M03 — compile, Test:compile and test passed, 4 tests including API lifecycle, JWT time and signature checks and concurrent refresh reuse. Full claim matrix pending.

M04 — compile, Test:compile, 4 tests and Compose config passed. State binding, replay and database session revocation covered. Keycloak login, nonce rejection and key rotation integration pending.

M05 — compile, Test:compile and 4 tests passed including default grants and denied promotion. Full role matrix and field errors pending.

M06 — compile, Test:compile and 5 tests passed including 20 concurrent calls and outage on locally compiled Redis 7.4.2. Refill and expiry tests pending.

M07 — compile, Test:compile and 6 tests passed including Akka TestKit resume. Stop and restart tests pending.

M08 — compile, Test:compile and 6 tests passed including 100000-row import and export, claim race, cancellation, idempotency and stale finalization. Crash recovery and load profiling pending.

M09 — compile, Test:compile and 7 tests passed including closed, open, half-open and recovery transitions.

M10 — Formatting, compile and Test:compile passed. 8 tests passed including lease recovery, 1 Docker suite canceled. Coverage reported separately. Load run pending.

M11 — compile, Test:compile, 9 tests passed including metrics authorization. Docker suite canceled. Live trace export, DB pool metrics and dashboard validation pending.

M12 — Workflow YAML parsed. Local scalafmtCheckAll, compile, Test:compile, 9 tests and dist passed. 1 Docker cancellation. GitHub runner and Trivy scans unverified.

## Resume after reconstruction
Read docs/validation-report.md for current evidence. Earlier entries above describe checkpoint-time limitations. Validate against fresh temporary services. Use the Docker context socket, CONTAINERS=true and a Redis 7 executable. Keep production secrets and unredacted logs out of test artifacts. Check scripts/smoke.py only against isolated disposable deployments. Source archives exclude README.recovered.md. Each sibling platform-artifacts record has a matching ZIP, bundle and full commit ID.

M13 includes an ADR on dependency security overrides. The full test run requires containers and local native postgres test binaries, plus REDIS_SERVER on this host. Check the final report and remaining limitations before changing the release status. Preserve the external checkpoint directory.

Before exporting a distribution inspect unzip -Z1 target/universal/*.zip. Native Packager can include ignored root README variants. Keep the Universal mapping exclusion and verify both stage and dist.

The post-M13 upload release adds evolution 6. Keep conf/routes, the three mounted .routes files, docs/api/routes.md and docs/api/openapi.yaml synchronized. Run RouteContractSpec and UploadSpec plus the Docker-enabled suite. Never log signed URLs. Read docs/architecture/system-design.md and docs/code-review.md for current limits. Avoid overlapping legacy cleanup workers with new uploads.

S3 checkpoint — evolution 7 and conf/s3.routes add seven owner-scoped operations. Read docs/api/s3.md. With Colima running and Kubernetes disabled, source scripts/container-env.sh and run the complete Java 25 sbt suite. Container mode supplies Redis, PostgreSQL, Keycloak and Moto. Native Redis is only required in fallback mode. Keep synthetic credentials isolated and never log grants. Check docs/validation-report.md before claiming AWS or native Linux validation. Use scripts/snapshot.sh S3 for the external commit record.

Platform follow-up — use Java 25, Scala 2.13.18, Play 2.9.12, Akka 2.6.21 and sbt-scoverage 2.4.5. Check docs/architecture/system-design.md for the role catalog, Redis device requirements and split write/progress transactions. Login again after upgrading. Keep the Redis Lua script and refresh-family behavior synchronized. Regenerate router comments with python3 scripts/route-contracts.py and verify --check. Test with Colima, CONTAINERS=true and the complete suite including JobActorsSpec. Use scripts/snapshot.sh Platform after reviewing changes.

Java 25 checkpoint — select JDK 25 for sbt and verify the JVM in the build log. Docker and CI also use 25. Preserve Java 27 on this Mac. Follow howto.md for the Homebrew JAVA_HOME path. Previous Java 21 results are historical.
