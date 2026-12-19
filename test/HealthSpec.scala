import org.scalatest.funsuite.AnyFunSuite
import play.api.test.Helpers._
import play.api.test.FakeRequest
import play.api.inject.guice.GuiceApplicationBuilder

class HealthSpec extends AnyFunSuite {
  test("liveness through Play router") {
    val app = new GuiceApplicationBuilder().build()
    running(app) {
      assert(
        route(app, FakeRequest(GET, "/health").withHeaders("Host" -> "localhost")).exists(status(_) == OK)
      )
    }
  }
}
