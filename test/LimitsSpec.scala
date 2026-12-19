import org.scalatest.funsuite.AnyFunSuite
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.test.Helpers._
import scala.concurrent.Future
import scala.concurrent.ExecutionContext.Implicits.global

class LimitsSpec extends AnyFunSuite {
  test("independent clients share atomic Redis budget and fail on outage") {
    val fixture = new TestRedis
    import fixture._
    val app = new GuiceApplicationBuilder().configure("limits.uri" -> s"redis://$host:$port").build()
    running(app) {
      val limits = app.injector.instanceOf[services.Limits]

      try {

        val results = await(Future.sequence((1 to 20).map(_ => limits.take("auth", "shared"))))
        assert(results.count(_ == 0) == 10)
        assert(results.count(_ > 0) == 10)
        scala.util.Using.resource(new redis.clients.jedis.Jedis(host, port)) { client =>
          val key = "limit:auth:" + services.Opaque.digest("shared")
          assert(client.ttl(key) > 0 && client.ttl(key) <= 60)
          client.hset(key, "at", "0")
          assert(await(limits.take("auth", "shared")) == 0)
          client.pexpireAt(key, 1L)
          assert(!client.exists(key))
          assert(await(limits.take("auth", "shared")) == 0)
        }
      } finally stop()
      assert(await(limits.take("auth", "outage").failed).isInstanceOf[Exception])
    }
  }
}
