# Scala backend platform
Reconstruction in progress. See [acceptance tracker](docs/milestones.md) and [validation](docs/validation-report.md). Keep development services on loopback.

Use JDK 21 and sbt 1.10.7. Copy .env.example to .env, fill blank secrets independently with openssl rand -hex 32, then run

```sh
set -a
source .env
set +a
docker compose config --quiet
docker compose up -d
sbt run
curl -i http://localhost:9000/health
curl -i http://localhost:9000/ready
```

Use -Dconfig.resource=production.conf with PLAY_SECRET_KEY and APP_HOST outside development. Play manages coordinated shutdown on TERM.

Build with Scala 2.13.16, Play 2.9.7 and Akka 2.6.21. See [version selection](docs/adr/001-runtime.md).
