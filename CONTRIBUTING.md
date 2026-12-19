# Contributing
Use JDK 21, sbt 1.10.7 and a Redis 7 executable. Run sbt scalafmtAll, sbt test and git diff --check. Set CONTAINERS=true to exercise Docker-backed dependencies. Review SQL up and down changes, concurrency behavior and permission checks before proposing changes. Keep secrets and generated output outside Git.
