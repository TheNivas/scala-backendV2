# Backend code review

Baseline 8c615c6. Reviewed Play route dispatch, body parsers, upload admission, owner predicates, PostgreSQL publication and cleanup, worker recovery, and the HTTP contract. This is a source and integration review. It does not include a penetration test.

## Findings addressed

| Priority | Evidence and effect | Change and regression check |
|---|---|---|
| High | The old Jobs.submit used Action.async with a temporary-file parser and checked permissions inside the action. A request could occupy temp storage before authentication. | [Jobs](../app/controllers/Jobs.scala) checks access and Idempotency-Key before materializing the legacy parser. The new [signed PUT](../app/controllers/Uploads.scala) uses an EssentialAction and streams to the database. |
| High | The previous one-hour orphan query considered only jobs. Reusing it for a separate upload step could delete the beginning of a slow or unsubmitted object. | [JobsDao.cleanup](../app/repositories/JobsDao.scala) now checks both references. Claimed transfers get a two-hour abandonment window, longer than the stream deadline. [Evolution 6](../conf/evolutions/default/6.sql) adds a job input index. |
| High | A client retry or simultaneous PUT against a reusable URL could overwrite data or interleave writes. | [UploadDao.claim](../app/repositories/UploadDao.scala) updates only PENDING rows before accepting the stream. [UploadSpec](../test/UploadSpec.scala) sends concurrent PUTs and expects one 201 and one 409. Only complete digest-verified rows are readable. |
| Medium | Generic view and operation path variables accepted unspecified strings, and the previous reverse role route generated a non-exhaustive match warning. | [API routes](../conf/api.routes) map each operation to a separate entry. The undocumented /jobs/{id}/detail alias is removed. Use GET /api/v1/jobs/{id}. [RouteContractSpec](../test/RouteContractSpec.scala) compares all mounted method and path pairs. |
| Medium | The previous API description omitted named contracts for many successful responses and had no operation IDs. | [OpenAPI](api/openapi.yaml) provides security schemes, request and response entities, media types, parameters, error shapes and stable operation names. |

## Remaining findings and decisions

1. **High for a public multi-tenant deployment — capacity across accounts.** [UploadDao.reserve](../app/repositories/UploadDao.scala) budgets declared bytes per owner. Linked files remain charged. [JobsDao](../app/repositories/JobsDao.scala) retains job rows, and the legacy CSV path has an independent 32 MiB per-request limit. Multiple accounts and exports can exceed available database space. Set tenant-wide budgets, database free-space alerts, retention policy and admission thresholds before public intake. Benchmark WAL, replica lag and restore times with realistic files.
2. **Medium — legacy idempotency collision.** [JobsDao.enqueue](../app/repositories/JobsDao.scala) returns the existing job for the same owner and key even when the new payload or kind differs. A new legacy import can write duplicate chunks before discovering the conflict. Persist a request fingerprint and reject mismatches with 409 when changing that contract. The new import endpoint reserves a separate key namespace and locks the uploaded object.
3. **Medium — operational visibility.** [Runner.poll](../app/services/Runner.scala) recovers unexpected failures to Unit. Repeated database errors can stall processing without a dedicated poll-failure metric. Add a bounded error category counter and alert on oldest eligible job age. The HTTP histogram ends at response creation and does not measure streamed download completion.
4. **Medium — untrusted content.** SHA-256 verifies an expected byte sequence, not content safety. The server serves attachments as opaque bytes and parses only the restricted CSV dialect on request. Add quarantine and malware scanning before introducing shared downloads or public rendering. Keep signed query parameters out of proxy logs and trace exports.
5. **Medium — credentials in an issued capability.** Access is checked when issuing the grant. A subsequent role change does not invalidate an outstanding PUT. A recipient can consume the grant and cause a failed transfer. Use a new grant after failure and introduce explicit revocation or reauthorization if policy requires immediate cancellation.
6. **Low — incomplete field diagnostics.** [Problems](../app/controllers/Problems.scala) normalizes error responses but currently leaves the errors array empty. Expose field codes for validation while excluding credentials, signed URLs and request bodies.

## Verification boundary

The live upload test streams a 33 MiB file and verifies a fresh digest on download. It exercises authorization, length and checksum validation, tampering, expired URL rejection, concurrent consumption, owner limits and idempotent import. It disables the rate-limiting filter to isolate upload behavior. The Compose smoke scenario uses Redis and the production-style server. No 1 GiB performance claim, two-hour abandonment simulation, multi-node chaos test or S3 integration is implied.

## S3 follow-up

- **High before production rollout.** PostgreSQL and S3 cannot commit atomically. A worker crash between CreateMultipartUpload and recording the provider ID can strand parts. Configure incomplete-upload lifecycle cleanup. A crash during verification can leave WRITING until expiry. Reconcile inventory with reservation state and active jobs.
- **Medium.** Signed URLs can remain valid after an API role change. A signed part can replace that part before assembly. Short grant lifetimes, owner-only completion and full read-back verification bound this risk. Redact credentials and URL queries across the entire request path.
- **Medium.** Moto covers the HTTP protocol locally. Confirm IAM, CORS, signature rejection, conditional writes, encryption and recovery under interrupted large transfers in an isolated AWS account before release. Test proxy timeouts against the full verification read.
