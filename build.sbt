name := "scala-backend-platform"
version := "0.1.0"
scalaVersion := "2.13.18"
enablePlugins(PlayScala)
libraryDependencies ++= Seq(guice, ws,
  "com.typesafe.akka" %% "akka-actor" % "2.6.21",
  "com.typesafe.akka" %% "akka-stream" % "2.6.21",
  "org.scalatest" %% "scalatest" % "3.2.19" % Test)
libraryDependencies += "com.typesafe.play" %% "play-test" % "2.9.12" % Test
Test / parallelExecution := false
libraryDependencies ++= Seq(
  "com.typesafe.play" %% "play-slick" % "5.4.0",
  "com.typesafe.play" %% "play-slick-evolutions" % "5.4.0",
  "org.postgresql" % "postgresql" % "42.7.15",
  "io.zonky.test" % "embedded-postgres" % "2.1.0" % Test excludeAll ExclusionRule(organization = "io.zonky.test.postgres"),
  "io.zonky.test.postgres" % ("embedded-postgres-binaries-" + (if (sys.props("os.name").startsWith("Mac")) "darwin" else "linux") + (if (sys.props("os.arch") == "aarch64") "-arm64v8" else "-amd64")) % "16.6.0" % Test)
libraryDependencies ++= Seq("com.nimbusds" % "nimbus-jose-jwt" % "10.11.1", "org.mindrot" % "jbcrypt" % "0.4")
libraryDependencies += "redis.clients" % "jedis" % "5.2.0"
libraryDependencies += "com.typesafe.akka" %% "akka-testkit" % "2.6.21" % Test
libraryDependencies ++= Seq(
  "org.testcontainers" % "postgresql" % "1.21.3" % Test,
  "com.typesafe.akka" %% "akka-stream-testkit" % "2.6.21" % Test)
libraryDependencies ++= Seq(
  "io.prometheus" % "simpleclient_hotspot" % "0.16.0",
  "io.prometheus" % "simpleclient_common" % "0.16.0",
  "io.opentelemetry" % "opentelemetry-api" % "1.46.0")
Test / javaOptions += "-Dapi.version=1.44"

// Align Jackson modules together for Scala module binary compatibility.
val jacksonVersion = "2.18.13"
dependencyOverrides ++= Seq(
  "com.fasterxml.jackson.core" % "jackson-annotations" % jacksonVersion,
  "com.fasterxml.jackson.core" % "jackson-core" % jacksonVersion,
  "com.fasterxml.jackson.core" % "jackson-databind" % jacksonVersion,
  "com.fasterxml.jackson.dataformat" % "jackson-dataformat-cbor" % jacksonVersion,
  "com.fasterxml.jackson.datatype" % "jackson-datatype-jdk8" % jacksonVersion,
  "com.fasterxml.jackson.datatype" % "jackson-datatype-jsr310" % jacksonVersion,
  "com.fasterxml.jackson.module" % "jackson-module-parameter-names" % jacksonVersion,
  "com.fasterxml.jackson.module" %% "jackson-module-scala" % jacksonVersion,
  "com.google.guava" % "guava" % "33.7.2-jre")
excludeDependencies += ExclusionRule("org.lz4", "lz4-java")
libraryDependencies += "at.yawk.lz4" % "lz4-java" % "1.16.0"

// Native Packager also discovers untracked README variants in the working tree.
Universal / mappings ~= (_.filterNot { case (file, _) =>
  file.getName == "README.recovered.md" || file.getName.startsWith(".env") ||
    file.getName.endsWith(".pem") || file.getName.endsWith(".key")
})

// Keep the synchronous S3 transport off Play and Akka dispatchers.
val awsSdkVersion = "2.61.4"
libraryDependencies ++= Seq(
  ("software.amazon.awssdk" % "s3" % awsSdkVersion)
    .exclude("software.amazon.awssdk", "netty-nio-client")
    .exclude("software.amazon.awssdk", "apache-client"),
  "software.amazon.awssdk" % "url-connection-client" % awsSdkVersion,
  "software.amazon.awssdk" % "sts" % awsSdkVersion exclude("software.amazon.awssdk", "netty-nio-client") exclude("software.amazon.awssdk", "apache-client")
)

// Keep the Play Slick transitive JDBC modules on the framework patch level.
dependencyOverrides ++= Seq("play-jdbc-api", "play-jdbc-evolutions").map(
  module => "com.typesafe.play" %% module % "2.9.12"
)
