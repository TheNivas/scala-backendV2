import play.api.test.Helpers._
class TestRedis {
  val (host, port, stop) = if (sys.env.get("CONTAINERS").contains("true")) {
    val redis = new org.testcontainers.containers.GenericContainer[Nothing]("redis:7")
    redis.addExposedPort(6379)
    redis.start()
    (redis.getHost, redis.getMappedPort(6379).intValue(), () => redis.stop())
  } else {
    val socket = new java.net.ServerSocket(0)
    val nativePort = socket.getLocalPort
    socket.close()
    val server = new ProcessBuilder(
      sys.env.getOrElse("REDIS_SERVER", "redis-server"),
      "--port",
      nativePort.toString,
      "--bind",
      "127.0.0.1",
      "--save",
      ""
    ).redirectErrorStream(true)
    val process = server.start()
    val lines = scala.io.Source.fromInputStream(process.getInputStream).getLines()
    assert(lines.exists(_.contains("Ready to accept connections")))
    ("127.0.0.1", nativePort, () => { process.destroy(); process.waitFor(); () })
  }
  val uri = s"redis://$host:$port"
  def bearer(app: play.api.Application, id: java.util.UUID): String = {
    val identity = services.AccessIdentity(id, java.util.UUID.randomUUID(), java.util.UUID.randomUUID())
    require(await(app.injector.instanceOf[services.RedisSessionService].open(identity)))
    "Bearer " + app.injector.instanceOf[services.Tokens].sign(identity)
  }
}
