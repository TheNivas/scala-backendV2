# Dependency failures
```mermaid
stateDiagram-v2
 Closed --> Open : failure threshold
 Open --> HalfOpen : reset timer
 HalfOpen --> Closed : probe succeeds
 HalfOpen --> Open : probe fails
```
Redis admission, database readiness and identity requests have separate circuit breakers. Redis failures reject traffic. Health remains independent. Only identity GET transport IO failures receive up to two retries with exponential delay and jitter. A timeout does not cancel a Future. Bulkhead permits remain held until the original operation completes. Job retries are handled separately in PostgreSQL.
