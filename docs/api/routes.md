# HTTP contracts

See [OpenAPI](openapi.yaml) for authentication, schemas, headers and status codes. Inputs list body entities and explicit parameters. Authentication requirements are defined per operation in OpenAPI.

| Method and path | Summary | Input | Success and output | Behavior |
|---|---|---|---|---|
| `GET /health` | Check liveness | — | 200 Health | Does not contact dependencies. |
| `GET /ready` | Probe PostgreSQL | — | 200 Health | Runs SELECT 1 through a circuit breaker. |
| `GET /metrics` | Scrape metrics | — | 200 Text | Use an independent monitoring credential. |
| `POST /api/v1/auth/register` | Register an account | Registration | 200 TokenPair | Normalizes email and hashes the password. Duplicate email returns 409. |
| `POST /api/v1/auth/login` | Authenticate locally | Credentials | 200 TokenPair | Verify a local password and start a refresh family. |
| `POST /api/v1/auth/refresh` | Rotate credentials | RefreshToken | 200 TokenPair | Rotate both tokens for the active session. Replay revokes the family. |
| `POST /api/v1/auth/logout` | Revoke a family | RefreshToken | 204 — | Idempotent for a well-formed refresh token. The active JWT is revoked. |
| `GET /api/v1/me` | Read own account | — | 200 Profile | Requires profile.read. |
| `PUT /api/v1/users/{id}/roles/{name}` | Grant role | id, name | 204 — | Requires roles.write and a different target. Unchanged assignments return 403. |
| `DELETE /api/v1/users/{id}/roles/{name}` | Revoke role | id, name | 204 — | Requires roles.write and a different target. Unchanged assignments return 403. |
| `GET /auth/oidc/login` | Begin Keycloak login | — | 303 — | Creates a browser-bound five-minute transaction and S256 challenge. |
| `GET /auth/oidc/callback` | Finish login | code, state | 303 — | Consumes one state and validates the identity token before setting a session. |
| `GET /auth/oidc/me` | Resolve session | — | 200 BrowserIdentity | Looks up a hashed opaque session identifier. |
| `POST /auth/oidc/logout` | End local session | Origin | 204 — | Requires the configured browser origin. Keycloak SSO persists. |
| `POST /api/v1/jobs` | Queue import or export | CSV, Idempotency-Key, source | 202 JobReceipt | CSV up to 32 MiB for import. For export provide source and omit the body. Reuse a key only for the same request. |
| `GET /api/v1/jobs` | List visible jobs | offset, limit | 200 Job[] | Newest first. Operator and auditor roles can read across owners. |
| `GET /api/v1/jobs/{id}` | Read job | id | 200 Job | Fetch one visible job. |
| `GET /api/v1/jobs/{id}/progress` | Read progress | id | 200 Progress | Reports committed rows and current state. |
| `GET /api/v1/jobs/{id}/errors` | Read job errors | id | 200 string[] | Returns zero or one sanitized diagnostic. |
| `GET /api/v1/jobs/{id}/download` | Stream CSV | id | 200 CSV | Requires a completed export. Formula-like values are prefixed with a quote. |
| `POST /api/v1/jobs/{id}/retry` | Retry failure | id | 204 — | Reset attempts for a failed job. Invalid state returns 404. |
| `POST /api/v1/jobs/{id}/cancel` | Cancel work | id | 204 — | Invalidates the active fence. Previously committed rows remain. |
| `POST /api/v1/uploads/presign` | Reserve upload | UploadRequest | 201 UploadGrant | Requires uploads.own. Four active reservations per owner and a default 4 GiB reservation budget. Grant expires in 900 seconds. |
| `PUT /api/v1/uploads/{id}` | Store raw bytes | Bytes, id, expires, Content-Length | 201 UploadReceipt | Use the returned URL as issued, without an access JWT. No multipart or Content-Encoding. Claim is single use even on checksum failure. |
| `GET /api/v1/uploads/{id}` | Download attachment | id | 200 Bytes | Only the owner can read a verified object. Unlinked uploads expire after 24 hours. |
| `POST /api/v1/uploads/{id}/import` | Process uploaded CSV | id | 202 JobReceipt | Requires uploads.own and jobs.own. Repeated submissions return the same job. CSV validation is asynchronous. |
| `PUT /api/v1/s3/direct` | Proxy one file | Content-Length, X-Checksum-SHA256, binary | 201 UploadReceipt | Verify SHA-256 and publish up to 32 MiB. |
| `POST /api/v1/s3/presign` | Sign a single PUT | UploadRequest | 201 S3Grant | Send bytes to the URL with the returned headers within 15 minutes, then complete. |
| `POST /api/v1/s3/multipart` | Start multipart upload | UploadRequest | 201 S3Session | Reserve two hours. Use 8 MiB parts except for the final remainder. |
| `PUT /api/v1/s3/{id}/parts/{number}` | Proxy a part | id, number, Content-Length, binary | 200 PartReceipt | Send exact bytes for this one-based part. |
| `POST /api/v1/s3/{id}/parts/{number}/presign` | Sign a part | id, number | 201 S3Grant | PUT the corresponding slice to S3 using the returned headers. |
| `POST /api/v1/s3/{id}/complete` | Publish verified object | id | 201 UploadReceipt | Check parts, length and full SHA-256. Repeat to recover the receipt. |
| `DELETE /api/v1/s3/{id}` | Abort multipart upload | id | 204  | Cancel a pending multipart session. |
| `GET /api/v1/sessions` | List own sessions | Bearer | 200 DeviceSession[] | Most recent first with current flag. |
| `DELETE /api/v1/sessions/{id}` | Revoke device | Bearer, session UUID | 204 | Revoke active access and refresh family. |
