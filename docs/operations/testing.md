# Validation
Run sbt clean compile Test/compile test with redis-server on PATH or REDIS_SERVER pointing at the executable. The PostgreSQL suite starts a temporary native PostgreSQL 16.6 process. Run CONTAINERS=true sbt test with Docker available for PostgreSQL, Redis and Keycloak container probes. Use sbt clean coverage test coverageReport and then clean before packaging.

For a fresh isolated load environment export URL, RUN (unique alphanumeric ID) and PASSWORD (new random test password of 12 to 72 ASCII characters). Run k6 run load/jobs.js. The script creates a local account and retained jobs, polls to completion and verifies record counts and download length. Report sample size and polling interval alongside latency percentiles.

Source scripts/container-env.sh before sbt on Colima or Linux. Container mode includes Moto and supplies Redis without a local executable. Test JVMs use Docker API 1.44 for compatibility with Engine 29.

Use JDK 25 for local sbt, CI and Docker. Verify java -version and javac -version in the shell that launches sbt. See [local setup](../../howto.md).

The session, PostgreSQL and upload suites now require isolated Redis fixtures too. Run python3 scripts/route-contracts.py --check before sbt. JobActorsSpec covers claim saturation, duplicate execution, draining and idle passivation. PostgresSpec covers device eviction, owner isolation, refresh rotation, logout and immediate JWT rejection.
