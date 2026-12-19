# Image dependency review
Trivy 0.77.0 found 14 high severity Java entries and zero critical entries in the first built application image. No severity exceptions were added. Keep the Play and Akka architecture. Change the affected dependency versions and rerun tests and scans.

| Component | Original | Selected | Initial high findings |
|---|---|---|---:|
| Jackson core and databind | 2.14.3 | 2.18.13 across all included modules | 8 |
| Guava | 32.1.3-jre | 33.7.2-jre | 1 |
| PostgreSQL JDBC | 42.7.7 | 42.7.15 | 2 |
| LZ4 Java | org.lz4 1.8.0 | at.yawk.lz4 1.16.0 | 3 |

The Jackson Scala module checks its compatible minor version at runtime. Pin the family together. Exclude the old LZ4 artifact to prevent duplicate classes. Reassess overrides when updating Play or Akka. Scanner results are specific to the scanned image, architecture and database snapshot.
