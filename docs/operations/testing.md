# Validation
Run sbt clean compile Test/compile test with redis-server on PATH or REDIS_SERVER pointing at the executable. The PostgreSQL suite starts a temporary native PostgreSQL 16.6 process. Run CONTAINERS=true sbt test with Docker available for PostgreSQL, Redis and Keycloak container probes. Use sbt clean coverage test coverageReport and then clean before packaging.

For an isolated load environment set URL to the base address, ACCESS to a fresh token, RUN to a unique label and run k6 run load/jobs.js. Inspect submitted jobs to completion. Record runner hardware, topology, result counts, latency percentiles, errors, RSS and heap before comparing runs. The scenario measures submission latency only.
