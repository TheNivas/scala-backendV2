name := "scala-backend-platform"
version := "0.1.0"
scalaVersion := "2.13.16"
enablePlugins(PlayScala)
libraryDependencies ++= Seq(guice, ws,
  "com.typesafe.akka" %% "akka-actor" % "2.6.21",
  "com.typesafe.akka" %% "akka-stream" % "2.6.21",
  "org.scalatest" %% "scalatest" % "3.2.19" % Test)
libraryDependencies += "com.typesafe.play" %% "play-test" % "2.9.7" % Test
Test / parallelExecution := false
libraryDependencies ++= Seq(
  "com.typesafe.play" %% "play-slick" % "5.4.0",
  "com.typesafe.play" %% "play-slick-evolutions" % "5.4.0",
  "org.postgresql" % "postgresql" % "42.7.7",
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
