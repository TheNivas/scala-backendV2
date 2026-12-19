# Scala backend platform — system design and implementation

This modular monolith serves two identity channels, stores large objects and processes CSV jobs. Each replica can handle HTTP requests and run background streams. PostgreSQL holds durable state shared by all replicas. Redis makes rate-limit decisions across replicas. The [contract index](../api/routes.md) and [OpenAPI document](../api/openapi.yaml) define the HTTP boundary.

## Infrastructure and trust boundaries

```mermaid
flowchart LR
  client[API client] -->|Bearer JSON or signed PUT| edge[TLS ingress]
  browser[Browser] -->|SameSite cookie| edge
  browser <-->|SSO| kc[Keycloak]
  edge --> svc[Service]
  subgraph replicas[Application replicas]
    api[Play filters and routers] --> auth[Access and services]
    auth --> dao[Slick repositories]
    auth --> upload[UploadStorage]
    poll[Lease poller] --> stream[Akka Streams]
    stream --> actors[Supervised validators]
    stream --> dao
    stream --> upload
  end
  svc --> api
  api --> redis[(Redis buckets)]
  auth <-->|Discovery and token exchange| kc
  dao --> pool[HikariCP]
  upload --> pool
  pool --> pg[(PostgreSQL)]
  migration[One-shot migration] --> pg
  kc --> kcdb[(Dedicated identity DB)]
  prom[Prometheus] -->|Private scrape| api
  graf[Grafana] --> prom
  api -. optional agent .-> collector[OTLP collector]
  upload -. S3 SDK v2 .-> bucket[(S3)]
```

This is the deployment design. Compose binds development ports to loopback and omits ingress, the collector and the dedicated identity database. The diagram's dotted connections show optional or future components. Use TLS and restrict metrics outside development. The public API and the database belong on separate networks. Kubernetes examples restrict ingress only, so define environment-specific egress before production use.

**Why a modular monolith.** Authorization, upload metadata and job creation share a database transaction boundary. Separate services would allow independent resource scaling but require a durable cross-service publication protocol and additional deployment coordination. The first useful split is compute. Set JOBS_ENABLED=false on HTTP-only replicas and keep at least one job-enabled replica for polling and cleanup. The current worker process still starts Play.

## Technology decisions

| Component | Role and benefit | Alternative and cost of this choice |
|---|---|---|
| Scala 2.13.18, Java 25, sbt 1.10.7 | Immutable case classes, typed errors, Futures, JVM tooling and reproducible dependency resolution | Scala 3 would require verifying Play plugins, macros and binary dependencies. Futures require explicit cancellation of underlying work. |
| Play 2.9.12, Guice, Play JSON and WS | Compiled routes, injected controllers, streaming request bodies and asynchronous OIDC HTTP requests | A lower-level HTTP library gives more direct transport control but requires wiring routing, lifecycle and filters. Guice wiring failures surface at startup. |
| PostgreSQL 16 and JDBC 42.7.15 | Foreign keys, unique constraints, MVCC and row locking protect account, upload and job invariants | A document database can simplify flexible payload storage but would move more cross-entity consistency into application code. Blob traffic increases WAL and backup sizes. |
| Slick 3.6.0, Play Slick 5.4.0, HikariCP 6.2.1 | Typed user table mapping, composable transactions, bounded JDBC workers and connections | Raw JDBC exposes more driver options. The DAO uses SQL for conditional updates and locking and a prepared JDBC batch inside SimpleDBIO for row writes. |
| Play Evolutions | Reversible numbered SQL scripts and schema history, executed once by Migrate | Flyway offers an independent migration toolchain. Evolutions shares framework configuration and requires deliberate execution outside replicas. |
| Redis 7, Jedis 5.2.0, Lua | Redis TIME and atomic bucket updates make admission consistent across replicas | Local buckets multiply capacity with replicas. Redis adds network dependency. Jedis runs on four dedicated threads with 32 queued tasks. |
| Nimbus JOSE JWT 10.11.1, jBCrypt 0.4, JCA | HS256 API tokens, RS256 browser ID token verification, password hashing and upload signatures | Opaque API sessions simplify revocation but require state lookup. HS256 verifiers hold signing authority. BCrypt uses cost 12 and a 72-byte ceiling. Keep authentication and upload keys separate. |
| Keycloak 26.1, OIDC authorization code and PKCE | Delegates browser identity, interactive login and SSO. The browser stores an opaque HttpOnly session handle. | Direct password handling couples the application to browser credentials. OIDC introduces issuer availability, JWKS rotation and redirect configuration. |
| Akka Actors and Streams 2.6.21 | Isolated worker supervision, bounded buffers, ordered asynchronous stages, backpressure and kill switches | An external broker offers independent queue scaling. PostgreSQL claims avoid a second durable queue and dual writes. Review Akka licensing and support before deployment. |
| Logback, Prometheus simpleclient 0.16.0, Grafana, OpenTelemetry API 1.46.0 | Structured event logs, scrape metrics, dashboard provisioning and tracing hooks | An integrated vendor agent can reduce operations work but couples storage and instrumentation. Trace export requires an SDK or agent. |
| ScalaTest 3.2.19, Play Test, Akka TestKit, Stream TestKit | Test API routes, actor supervision, stream demand and failure paths | Pure mocks cannot reproduce PostgreSQL locking, Redis scripting or Keycloak cookies. |
| Zonky PostgreSQL, native Redis, Testcontainers 1.21.3 | Real local engines plus Docker-backed integration tests including the identity provider | The native suite runs without Docker. Container tests check actual service images at the cost of startup time and a Docker daemon. |
| Scalafmt, scoverage, k6 | Formatting gates, statement and branch measurements, end-to-end workload scenarios | Coverage measures execution, not correctness. Workload results need a defined environment and sample size. |
| Docker, Compose, GitHub Actions, Kubernetes | Repeatable non-root packaging, local topology, verification and rollout manifests | Compose simplifies development. Kubernetes provides replica management, probes, HPA and disruption control but requires infrastructure operations. |
| Trivy, CycloneDX, Gitleaks, kubeconform | Image advisories, component inventory, secret checks and manifest validation | Each tool covers a separate risk. A passing schema check cannot prove a successful deployment. |
| OpenAPI 3.0.3 and Mermaid | Machine-readable contracts and versioned architecture diagrams | Route metadata can drift. RouteContractSpec compares mounted method and path pairs with OpenAPI on every test run. |

See [runtime alignment](../adr/001-runtime.md) and [dependency remediation](../adr/002-image-dependencies.md) for the patch selection and Jackson, Guava and LZ4 overrides.

## Request processing and identity

```mermaid
flowchart TD
  request[Incoming request] --> filters[Play host and security filters]
  filters --> limit{Rate limited path?}
  limit -->|Yes| redis{Redis admits?}
  redis -->|No| reject[429 or 503]
  redis -->|Yes| router[Mounted router]
  limit -->|No| router
  router --> bearer[JWT, Redis session and privileges]
  router --> oidc[State or session lookup]
  router --> signed[Verify signed PUT and claim row]
  bearer --> owner[Owner predicate or elevated grant]
  owner --> service[Service or repository]
  oidc --> service
  signed --> sink[Streaming byte sink]
```

The diagram focuses on protected operations. Health probes, first-party login and OIDC initiation have their own handlers. Play resolves the route and request metadata before invoking the action. The main router mounts browser and API routers. The latter mounts uploads. The Problems filter assigns a request ID, observes response creation latency and maps errors to problem details. Streaming transfer time can exceed response creation time.

- **API identity.** Registration normalizes email under a database unique index. BCrypt runs on a bounded executor. Access JWTs require HS256, at+jwt, issuer, exact audience, subject UUID, expiry and not-before. A signed sid and jti must match a live Redis device entry. Refresh stores only digests, locks family and token rows and consumes the predecessor in the same transaction that creates its successor. Reuse returns a rejected result while committing family revocation. A client must serialize refresh attempts.
- **Browser identity.** Login stores a five-minute transaction with browser binding, nonce and PKCE verifier. Callback consumes the matching state once, exchanges the code, verifies RS256 and checks issuer, audience, authorized party, times and nonce. Identity is keyed by issuer and subject. A fresh session is valid for eight hours. Exact Origin is required for local logout. Browser cookies never grant API upload access.
- **Authorization.** Each request loads assigned role names from PostgreSQL and resolves the static Role catalog. Registration assigns user through a trigger. Grant changes serialize under an advisory lock, recheck authority, reject self-edits and record an account event. Owner predicates stay in SQL. An auditor may inspect cross-owner jobs but cannot retrieve another user's original uploaded object through the upload API.
- **Admission.** Anonymous authentication uses IP buckets. Other API paths use a verified subject or IP fallback. Auth capacity is 10 with 0.5 tokens/s. General API capacity is 100 with 10 tokens/s. Both default to cost one and TTL 60 seconds. A signed PUT without bearer credentials uses the IP bucket. Ingress must preserve trustworthy client addressing or unrelated clients may share a budget.

## Signed large-file ingestion

The implementation uses [UploadSigner](../../app/services/UploadSigner.scala), [Uploads](../../app/controllers/Uploads.scala), [UploadDao](../../app/repositories/UploadDao.scala) and [UploadStorage](../../app/services/UploadStorage.scala). Apply [evolution 6](../../conf/evolutions/default/6.sql) before routing traffic. The upload table stores policy and lifecycle. Existing chunks store bytes by UUID and zero-based sequence.

```mermaid
sequenceDiagram
  participant C as Client
  participant A as Play
  participant D as PostgreSQL
  participant W as Job runner
  C->>A: POST presign with bearer, size and SHA-256
  A->>D: Lock owner and reserve immutable metadata
  D-->>A: PENDING
  A-->>C: 201 signed PUT URL and expiry
  C->>A: PUT raw bytes with signature
  A->>D: Claim PENDING to WRITING if unexpired
  alt Claim lost
    A-->>C: 409
  else Claim won
    loop Backpressured chunks
      A->>D: Insert one ordered chunk
      D-->>A: Acknowledge write
    end
    alt Length and digest match
      A->>D: Publish READY
      A-->>C: 201 receipt and Location
    else Mismatch
      A->>D: Mark FAILED
      A-->>C: Reject upload
    end
  end
  C->>A: Optional POST import with owner bearer
  A->>D: Lock upload and atomically link import job
  A-->>C: 202 job Location
  W->>D: Claim job and read ordered chunks
```

**Capability design.** The server generates the UUID. The signature covers a versioned domain, PUT, canonical upload path and expiry, separated by newlines. The immutable row binds that UUID to owner, length and lowercase SHA-256. HMAC-SHA256 uses a per-call Mac and URL-safe Base64 without padding. Signature comparison uses MessageDigest.isEqual. A signed URL can be delegated. Anyone holding it can attempt one write, including a deliberately bad write, until expiry. The URL grants no read or import permission. Do not log query strings, paste URLs into analytics or send them to another origin. Rotate the upload signing key on every replica together to invalidate outstanding grants. Removing a user's role does not itself revoke a grant already issued.

**Resource limits.** Reserve within a transaction that locks the owner row. A maximum of four active grants per owner and a default 4 GiB declared-byte budget prevent repeated reservations from bypassing single-file limits. The budget counts every retained upload row, including linked jobs and failed rows until cleanup. A process-local semaphore admits four concurrent PUT bodies. These controls do not impose a global disk budget or limit total accounts. Size shared storage and monitor WAL, free space and rejected reservations.

**Streaming.** Require raw application/octet-stream. Reject Content-Encoding. When supplied, Content-Length must match. Independently count bytes in the stream, enforce the signed limit and hash accepted data. Akka groups incoming fragments around 64 KiB or one second. One asynchronous database write per stream preserves order and propagates downstream demand. The server never builds a whole-file byte array. A 1 GiB object at 64 KiB per chunk implies about 16,384 inserts plus reads, before accounting for partial groups. This is a sizing estimate. The 45-second idle and 90-minute stream deadlines are distinct from the 15-minute deadline to start. Configure ingress to stream request bodies and permit the intended size and duration.

```mermaid
stateDiagram-v2
  [*] --> PENDING : reserve
  PENDING --> WRITING : atomic claim
  PENDING --> [*] : expire unused
  WRITING --> FAILED : transfer or integrity failure
  WRITING --> READY : verified commit
  WRITING --> [*] : abandoned for two hours
  FAILED --> [*] : cleanup
  READY --> [*] : unlinked after 24 hours
  READY --> READY : link to a job
```

**Visibility and recovery.** Chunks commit independently, so no transaction holds a JDBC connection for an entire transfer. Only READY rows pass the owner read predicate. The conditional update allows one PUT winner across replicas. If the response is lost, check the owner GET before requesting another URL. Obtain a new grant for interrupted or failed data. There is no byte-range resume. A cleanup task runs on job-enabled replicas after one minute and every 30 minutes thereafter. It removes expired unlinked metadata and removes orphan chunks older than one hour. The two-hour writing allowance protects live transfers. A linked upload follows job retention and remains charged to its owner. Operators need an explicit retention policy for old jobs.

## Job execution and failure semantics

The legacy CSV POST checks bearer grants and the idempotency key before the 32 MiB temporary-file parser. For uploaded CSV the import action locks one READY row and creates a job plus the upload link in one transaction. Its reserved key prefix cannot be supplied through the public idempotency header. Repeat requests return the original job UUID. A successful byte upload validates integrity only. CSV content is validated asynchronously.

```mermaid
flowchart LR
  claim[SKIP LOCKED claim] --> read[Read chunks]
  read --> frames[Split records at LF]
  frames --> batch[250 rows or 250 ms]
  batch --> workers[Four ordered async validations]
  workers --> buffer[64 row backpressure buffer]
  buffer --> write[500 rows or 500 ms]
  write --> fence{Lease and fence valid?}
  fence -->|Yes| commit[Three parallel batch writes] --> progress[Ordered progress updates]
  fence -->|No| stop[Stop stale attempt]
  progress --> finish[Conditional completion]
```

Two concurrent polls per replica are the default. A 30-second lease is renewed by heartbeat every five seconds and by committed batches. Reclamation increments the fence. Cancellation increments it again so stale writes and completion fail. Jobs replay from offset zero after interruption. Unique job and sequence keys make repeated writes harmless for this deterministic transform. Already committed effects survive cancellation. Keep the parser and transform version stable across retries. Export reads 500 rows per page and streams CSV with formula-like values prefixed by a quote.

The supervisor routes round-robin to four workers. Mailboxes have 64 entries with zero push wait. The ask timeout is three seconds. Invalid input resumes, illegal state stops the worker and DeathWatch replaces it, unexpected exceptions restart within the configured budget. Restart does not replay the failed message. Only recognized transient failures enter bounded job retry. See [job states](jobs.md) and [breaker thresholds](resilience.md).

## Storage decision and S3 publication

| Choice | Benefit | Operational cost |
|---|---|---|
| Current PostgreSQL chunks | Shared reads across replicas, no user-controlled path, existing backup and job recovery model | Database write amplification, WAL, retained bytes and one application network hop per byte |
| Node-local filesystem | Low per-chunk SQL cost and simple sequential IO | Pod loss and cross-node reads require persistent shared volumes or affinity, plus safe path and cleanup handling |
| Direct object storage | Moves bulk transport outside Play, supports multipart retry and separate retention | Requires private bucket controls, provider signing, checksum verification, lifecycle cleanup and publication reconciliation |

PostgreSQL owns authorization, reservation accounting and publication state for both adapters. Evolution 7 adds S3 mode, bucket, upload ID and verified ETag. The server derives each key from owner and object UUIDs. A conditional write guards against overwrites. A database transition claims completion before remote I/O, keeping SQL connections available while S3 assembles parts. An already published object returns the same receipt on retry. See the [multipart sequence and deployment guide](../api/s3.md).

AWS SDK v2 supplies SigV4 signing, paginated part listings and the default workload credential chain including STS. The synchronous URLConnection transport keeps an additional Netty stack out of Play. Four dedicated workers and a queue of sixteen bound blocking SDK work per process. This favors a small dependency surface and predictable concurrency at the cost of throughput during slow transfers. Direct proxy requests also have a four-permit gate and a 32 MiB cap, bounding active file payloads at 128 MiB per replica. Provision additional temporary space for failed cleanup and other parsers.

For client-to-S3 writes the server streams the full object through SHA-256 before publication. This adds a full storage read and increases completion latency. Multipart ETags serve as concurrency validators. Downloads and CSV jobs fetch one 1 MiB range per pull with If-Match, trading more GET requests for bounded memory and backpressure. PostgreSQL chunks remain readable without S3. Unlinked published objects receive 24 hours of retention. Job-enabled replicas process up to 32 expired objects per cleanup pass and remove remote data before deleting metadata.

## Deployment, observability and evidence

Use a schema-privileged one-shot migration process followed by DML-only application replicas. Budget eight JDBC connections per application replica plus migrations and operational headroom. Connection acquisition defaults to three seconds and the Slick queue is bounded at 128. A Future timeout cannot release an underlying connection or cancel a remote call by itself. Keep connection and socket timeouts explicit.

The non-root container starts the Play distribution with JVM heap percentage settings. SIGTERM stops polling and drains the stream. Unfinished work becomes eligible after lease expiry. The Kubernetes template includes readiness, liveness, resource limits, HPA, PDB and ingress policy. See [deployment and restore](../operations/deployment.md), [telemetry](../operations/telemetry.md), [CI](ci.md) and [measured validation](../validation-report.md). The production release boundary includes quota monitoring, trusted proxy configuration, recovery drills, support review and workload-specific capacity tests.

## Rendered diagrams
[Infrastructure](../images/system-design-1.svg) · [Request flow](../images/system-design-2.svg) · [Upload sequence](../images/system-design-3.svg) · [Lifecycle](../images/system-design-4.svg) · [Job pipeline](../images/system-design-5.svg)

## Session and authorization decisions

```mermaid
flowchart LR
  api[Bearer request] --> signature[Verify JWT and claims]
  signature --> device{Active sid and jti?}
  redis[(Redis hash and ZSET)] --> device
  device -->|No| deny[401]
  device -->|Yes| assignment[Read user_roles]
  pg[(PostgreSQL)] --> assignment
  assignment --> role[Static Role to Privilege union]
  role --> check{AuthorizationAction}
  check -->|Denied| forbidden[403]
  check -->|Allowed| owner[Owner scoped repository]
```

AuthenticatedAction checks the token and Redis before resolving privileges. AuthorizationAction accepts a single privilege or any member of a set. Empty sets and unknown roles grant nothing. The role catalog lives in domain/Role.scala. The user role grants profile.read, uploads.own and jobs.own. Admin adds roles.write and jobs.manage.all. Operator adds jobs.manage.all. Auditor adds jobs.read.all. Role assignment changes apply on the next request. Changes to mappings require a release. Historical role_permissions rows remain for schema compatibility and do not control requests. Compare production mappings with the catalog before switching over, especially any local restrictions.

PlatformSlickTables uses lifted queries for typed assignments. Plain SQL expresses advisory locks, conditional transitions and SKIP LOCKED claims. SimpleDBIO uses one JDBC prepared batch for up to 500 rows to reduce per-row execution overhead. The upload UUID serves as the public storage key. UploadRepository.findByStorageKey resolves it within the caller's ownership scope. The submit transaction rechecks ownership and readiness under FOR UPDATE so an intervening cleanup cannot turn the preliminary lookup into a dangling job.

Redis stores a per-owner hash mapping family UUID to active jti and a sorted set scored by Redis issuance or rotation time. A Lua script updates both structures, enforces the cap and places replaced IDs under jwt:revoked:<jti> for 600 seconds. Positive membership is required even if the revocation marker expires. This bounds per-device active state and adds a network dependency to every authenticated request. Redis Cluster would require redesigning the revocation keys and slot placement.

PostgreSQL holds hashed refresh credentials with a fixed 30-day family deadline. Redis tracks activity with a 30-day inactivity cutoff. Redis listings can include expired SQL families until inactivity cleanup. A refresh must succeed in PostgreSQL and rotate an existing Redis entry. It cannot recreate an evicted device. An interruption between the two stores can consume a refresh credential without delivering a replacement. Require a fresh login in that case. Never restore an old Redis snapshot as authoritative session state. Drain traffic and invalidate sessions on rollback or restore.
