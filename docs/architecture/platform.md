# System
```mermaid
flowchart LR
 APIClient -->|JWT| Play
 Browser -->|cookie| Play
 Browser --> Keycloak
 Play --> Keycloak
 Play --> Redis
 Play --> PostgreSQL
 Prometheus --> Play
 Grafana --> Prometheus
```
# Components
```mermaid
flowchart TB
 Filters --> Controllers --> Access --> Services
 Services --> Repositories --> Slick --> PostgreSQL
 Runner --> Streams --> Workers
 Runner --> JobsDao --> Slick
```
# Refresh sequence
```mermaid
sequenceDiagram
 Client->>API: POST refresh
 API->>Postgres: Lock digest and family
 alt valid unused token
 Postgres->>Postgres: Consume and insert successor
 Postgres-->>API: Commit owner
 API-->>Client: Token pair
 else consumed
 Postgres->>Postgres: Commit family revocation
 API-->>Client: Unauthorized
 end
```
# Data model
```mermaid
erDiagram
 USERS ||--o{ FAMILIES : owns
 FAMILIES ||--o{ REFRESH_TOKENS : rotates
 USERS ||--o{ IDENTITIES : maps
 USERS ||--o{ SESSIONS : authenticates
 USERS ||--o{ USER_ROLES : has
 ROLES ||--o{ USER_ROLES : assigns
 ROLES ||--o{ ROLE_PERMISSIONS : grants
 PERMISSIONS ||--o{ ROLE_PERMISSIONS : defines
 USERS ||--o{ JOBS : submits
 JOBS ||--o{ JOB_ROWS : writes
 USERS ||--o{ ACCOUNT_EVENTS : records
```
