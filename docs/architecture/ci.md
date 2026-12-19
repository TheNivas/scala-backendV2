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
