import org.scalatest.funsuite.AnyFunSuite
import play.api.test.Helpers._
import play.api.test.FakeRequest
import play.api.inject.guice.GuiceApplicationBuilder

class MetricsSpec extends AnyFunSuite {
  test("scrape requires separate authorization") {
    val key = services.Opaque.fresh()
    val app = new GuiceApplicationBuilder().configure("metrics.token" -> key, "jobs.enabled" -> false).build()
    running(app) {
      val req = FakeRequest(GET, "/metrics").withHeaders("Host" -> "localhost")
      assert(route(app, req).exists(status(_) == FORBIDDEN))
      val ok = route(app, req.withHeaders("Authorization" -> ("Bearer " + key))).getOrElse(fail())
      assert(status(ok) == OK)
      assert(contentAsString(ok).contains("platform_http_seconds"))
    }
  }
}
