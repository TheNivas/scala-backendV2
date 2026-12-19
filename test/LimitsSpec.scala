import org.scalatest.funsuite.AnyFunSuite
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.test.Helpers._
import scala.concurrent.Future
import scala.concurrent.ExecutionContext.Implicits.global

class LimitsSpec extends AnyFunSuite {
  test("independent clients share atomic Redis budget and fail on outage") {
    val socket = new java.net.ServerSocket(0)
    val port = socket.getLocalPort
    socket.close()
    val redis = new ProcessBuilder(
      sys.env.getOrElse("REDIS_SERVER", "redis-server"),
      "--port",
      port.toString,
      "--bind",
      "127.0.0.1",
      "--save",
      ""
    ).redirectErrorStream(true)
    val app = new GuiceApplicationBuilder().configure("limits.uri" -> s"redis://127.0.0.1:$port").build()
    running(app) {
      val limits = app.injector.instanceOf[services.Limits]
      val process = redis.start()
      try {
        val lines = scala.io.Source.fromInputStream(process.getInputStream).getLines()
        assert(lines.exists(_.contains("Ready to accept connections")))
        val results = await(Future.sequence((1 to 20).map(_ => limits.take("auth", "shared"))))
        assert(results.count(_ == 0) == 10)
        assert(results.count(_ > 0) == 10)
      } finally { process.destroy(); process.waitFor() }
      assert(await(limits.take("auth", "outage").failed).isInstanceOf[Exception])
    }
  }
}
