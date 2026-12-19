# Job processing
```mermaid
stateDiagram-v2
 [*] --> QUEUED
 QUEUED --> RUNNING : claim
 RUNNING --> RUNNING : reclaim expired lease and increment fence
 RUNNING --> FAILED
 RUNNING --> QUEUED : transient retry
 FAILED --> QUEUED : manual retry
 RUNNING --> COMPLETED
 QUEUED --> CANCELLED
 RUNNING --> CANCELLED
```

Each claim uses SKIP LOCKED. Processing restarts at the first chunk after a crash. Writes use deterministic record offsets and a unique key. The same transaction checks the active fence and advances progress. Cancellation and completion serialize on the job row. Prior commits remain. A heartbeat detects cross-replica cancellation and aborts the stream. Shutdown stops polling and drains, then abandoned leases expire after 30 seconds. Provision space for inputs and outputs. Retention of completed jobs requires operator policy.
