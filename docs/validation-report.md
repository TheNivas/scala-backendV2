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
