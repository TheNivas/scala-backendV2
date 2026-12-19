# CI
```mermaid
flowchart LR
 PR --> Build
 Push --> Build
 Build --> Testcontainers --> Coverage --> Package --> Scan --> Image --> SBOM
 SBOM --> Artifact
 SBOM --> Tag --> OCI --> Artifact
```
No publishing permissions. Tag builds create an offline OCI archive with build provenance. The release rebuild and test image may differ when upstream tags change. Verify the final digest and rescan before distribution. No vulnerability exceptions approved.

## Failure diagnostics

Successful sbt steps discard console output. On failure the wrapper prints the final 300 lines and preserves the exit status. The verify job uploads filtered access, application and error events only after failure, with three days of retention. The filter excludes IP addresses, free-form messages and request data. Failures before application startup may have no diagnostic artifact. Check the failed step in GitHub Actions for build or scanner errors.

GitHub keeps standard workflow records and action output according to repository retention settings. Successful release artifacts, SBOMs and local Logback files are unchanged.
