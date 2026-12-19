# Deployment guide
## Local only
Populate .env, restrict file permissions and use Docker Compose supporting environment-backed secrets. Run docker compose --profile platform config --quiet and docker compose --profile platform up --build. The migration container exits before app startup. PostgreSQL and Redis have persistent volumes. Development Keycloak imports a confidential client on startup and uses ephemeral storage. Host login uses localhost on port 8080. The local Compose config rewrites backchannel URLs to the internal Keycloak address. Never enable this configuration outside loopback development.

For an isolated fresh database run SMOKE_URL=http://localhost:9000 python3 scripts/smoke.py with METRICS_TOKEN exported. This creates an account and retained jobs. Use docker compose --profile platform down to stop without deleting named volumes.

## Packaged application
Run sbt stage. From target/universal/stage run the repository scripts/start.sh migrate with elevated schema credentials once. Check exit status and schema before starting scripts/start.sh with runtime credentials. The image executes the same script. Use a separate DML-only role with sequence permissions. Keep MIGRATE unset on replicas. Configure JDBC query and connection timeouts, TLS verification and pool limits per deployment. Terminate with SIGTERM and allow 60 seconds. Tune JAVA_TOOL_OPTIONS for container memory and CPU. Check /health and /ready before admitting traffic.

## Kubernetes example
Review infra/k8s/platform.yaml and split the resources before use. Replace image references with verified digests, update hostnames, configure TLS ingress and restrict metrics to monitoring. Provision a persistent external Keycloak with its own PostgreSQL, S256 client, exact callback and managed signing keys. Supply platform-migration and platform-runtime secrets via a secret manager with DATABASE_URL, DATABASE_USER, DATABASE_PASSWORD, REDIS_URI, JWT_SECRET_BASE64, PLAY_SECRET_KEY, OIDC_CLIENT_SECRET and METRICS_TOKEN. ConfigMap provides APP_HOST, BROWSER_ORIGIN and OIDC_ISSUER. Use distinct database roles. Apply configuration first, run a uniquely named migration Job, wait for success and only then roll the Deployment. Verify namespace labels, egress policy, aggregate Hikari limits, disruption budget and HPA metrics. Review image advisories before any rollout.

## Backup and restoration
Use pg_dump -Fc --file=platform.dump on a secured backup host with connection settings supplied through PG environment and a protected password file. Encrypt and restrict backups and retain WAL for point-in-time recovery. Restore to a new isolated database with pg_restore --exit-on-error --no-owner --dbname=platform_restore platform.dump. Verify schema hashes, owner counts, lease state and token revocations before cutover. Stop writers and consumers for cutover. Revoke restored sessions and refresh families where rollback could resurrect access. Back up Keycloak separately. Prefer forward-compatible migrations and roll back code only after verifying schema compatibility. Never auto-apply destructive downs.

## Large uploads
Apply evolution 6 before updating any server or job-enabled process. Drain old cleanup workers before enabling uploads because they do not check the uploads table. Put UPLOAD_SIGNING_KEY in platform-runtime and use UPLOAD_ORIGIN for the public API origin, particularly if it differs from BROWSER_ORIGIN. Configure UPLOAD_OWNER_BYTES at least as large as UPLOAD_MAX_BYTES. Limit storage growth and alert on WAL pressure, free space and oldest pending cleanup. Keep at least one worker enabled. Never roll back the metadata table while uploaded data must remain available. Verify backups include both uploads and chunks. Configure proxy request-body and timeout limits explicitly, disable buffering for PUT and remove query strings from logs and traces.

## Optional S3 rollout

Drain older cleanup workers before evolution 7. Deploy the API and job workers with a consistent bucket and workload identity. Follow the [S3 rollout checks](../api/s3.md#deployment). Monitor failed cleanup, stale WRITING rows, temporary disk usage and S3 inventory. Preserve the bucket alongside database backups. A database restore alone cannot restore S3 payloads.

## Device session rollout

Before switching traffic, compare current role assignments and role_permissions with the static catalog in app/domain/Role.scala. Reconcile local exceptions explicitly. Drain older replicas and sign API users in again. Use identical MAX_DEVICES and Redis endpoint settings across replicas. Session keys contain identifiers only. Protect them as authentication state. A lost Redis primary or restored historical snapshot requires invalidation and reauthentication. Avoid restoring stale device hashes. Provision LOG_DIR as a private writable directory, especially with a read-only root filesystem.

## Read-only containers

The migration Job and API Deployment use UID and GID 10001, the runtime default seccomp profile, dropped capabilities and read-only root filesystems. Each pod has a writable, disk-backed emptyDir at /tmp. The migration gets 128 MiB and the API gets 2 GiB for temporary uploads, JVM files and rolling logs. Keep LOG_DIR under /tmp or mount another writable volume. Budget node ephemeral storage for concurrent requests and log rotation. Forward logs before pod replacement.

To check the manifests without starting Kubernetes, run `trivy config --severity HIGH,CRITICAL --exit-code 1 infra/k8s`. Run the separate image scan against the actual deployment image as well.
