import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.Duration
import org.scalatest.funsuite.AnyFunSuite
import play.api.test.{Helpers, TestServer}
import play.api.inject.guice.GuiceApplicationBuilder

class ServerSpec extends AnyFunSuite {
  test("start Play, probe liveness over HTTP and stop") {
    val server = TestServer(0, new GuiceApplicationBuilder().build())
    Helpers.running(server) {
      val port = server.runningHttpPort.getOrElse(fail("No HTTP listener"))
      val request = HttpRequest
        .newBuilder(URI.create(s"http://localhost:$port/health"))
        .timeout(Duration.ofSeconds(5))
        .build()
      val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
      assert(response.statusCode() == 200)
      assert(response.body().contains("UP"))
    }
  }
}
