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
