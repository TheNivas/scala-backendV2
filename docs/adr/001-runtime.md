# Align framework patch levels
The published play-slick_2.13 5.4.0 POM depends on Play 2.9.7, Slick 3.6.0 and Scala 2.13.16. Even Play 2.9.6 requests akka-actor 2.6.21. Align to 2.9.7 and 2.6.21 to avoid mixed runtime components and forced downgrades. Keep Akka 2.6 support, licensing and dependency security review open before release.

## Superseding runtime decision

The framework update selects Play 2.9.12 for the sbt plugin, tests and JDBC modules. Play Slick 5.4.0 still requests older JDBC artifacts, so build.sbt aligns these explicitly. The first compile with Scala 2.13.16 failed the SIP-51 check because the resolved scala-library was 2.13.18. The compiler now matches that library. Maven Central metadata for the Akka 2.6 line ended at 2.6.21 during validation. Keep actor, stream and both test kits aligned at that patch.

The previous sbt-scoverage 2.3.1 resolved a compiler plugin at 2.3.0 with no Scala 2.13.18 artifact. Upgrade sbt-scoverage to 2.4.5 and run both the instrumented and clean builds. Do not distribute instrumented classes.

## Java 25 LTS

Use Java 25 for local development, CI, the Docker builder and the runtime. The repository .java-version records the selection for version managers. On macOS, set JAVA_HOME explicitly so the Homebrew sbt wrapper uses the intended JDK. Java 27 remains available separately as a Homebrew dependency. The [Scala compatibility table](https://docs.scala-lang.org/overviews/jdk-compatibility/overview.html) lists Java 25 with Scala 2.13.17 or later. Keep the existing Scala 2.13.18, Play 2.9.12 and Akka 2.6.21 versions. Earlier validation results on Java 21 are historical.
