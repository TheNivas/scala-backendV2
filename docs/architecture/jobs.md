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

Each claim uses SKIP LOCKED. Processing restarts at the first chunk after a crash. Writes use deterministic record offsets and a unique key. Each batch checks its fence under a shared row lock. Ordered progress commits separately and rechecks the fence. Cancellation and completion serialize on the job row. Prior commits remain. A heartbeat detects cross-replica cancellation and aborts the stream. Shutdown stops polling and drains, then abandoned leases expire after 30 seconds. Provision space for inputs and outputs. Retention of completed jobs requires operator policy.

JobPollerActor reserves an inFlightClaims slot before creating each claim Future. The slot remains occupied until processing settles. Drain rejects ticks and waits for outstanding slots. JobSupervisionActor resolves or creates a child and forwards the lease in a single mailbox turn. JobEntityActor permits one execution at a time. The supervisor compares the idle epoch with the dispatch count before retiring a child after 30 seconds. This prevents an old timeout from retiring a newly busy child.

Ordered mapAsync(3) allows three batch upserts to overlap. A downstream mapAsync(1) publishes progress in input order without a shared application counter or mutex. PostgreSQL still takes locks to fence writers. A crash can leave committed rows ahead of progress. Replay upserts by job and sequence and only updates changed values. A shared job row lock permits concurrent writers while cancellation and lease takeover wait for those batch transactions.
