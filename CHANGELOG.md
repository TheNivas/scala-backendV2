# Changes
- M01 added the Play server, probes and local service definitions.
- M02 PostgreSQL 16 uses Play Slick 5.4.0 with HikariCP and PostgreSQL JDBC 42.7.7. Run MIGRATE=true sbt run once on a trusted development host, then stop and restart without MIGRATE. Keep migrations off on replicas. Set DATABASE_URL, DATABASE_USER and DATABASE_PASSWORD to override local settings. Readiness runs SELECT 1.
