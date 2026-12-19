import org.scalatest.funsuite.AnyFunSuite
import play.api.test.Helpers._
import play.api.test.FakeRequest
import play.api.inject.guice.GuiceApplicationBuilder

class HealthSpec extends AnyFunSuite {
  test("liveness through Play router") {
    val app = new GuiceApplicationBuilder().build()
    running(app) {
      val tid = "1234567890abcdef1234567890abcdef"
      val parent = "1234567890abcdef"
      val request =
        FakeRequest(GET, "/health").withHeaders("Host" -> "localhost", "traceparent" -> s"00-$tid-$parent-01")
      val child = header("traceparent", route(app, request).getOrElse(fail())).getOrElse(fail())
      assert(child.startsWith(s"00-$tid-") && !child.contains(s"-$parent-"))
      assert(
        route(app, FakeRequest(GET, "/health").withHeaders("Host" -> "localhost")).exists(status(_) == OK)
      )
    }
  }
  test("MDC and span identifiers survive callbacks and restore the parent scope") {
    val trace = services.TraceContext.start(play.api.mvc.Headers("traceparent" -> "invalid"))
    val ec = new services.MdcPropagatingExecutionContext(scala.concurrent.ExecutionContext.parasitic, trace)
    org.slf4j.MDC.put("traceId", "outer")
    try {
      val ids =
        await(scala.concurrent.Future(org.slf4j.MDC.get("traceId") -> org.slf4j.MDC.get("spanId"))(ec))
      assert(ids == (trace.traceId -> trace.spanId))
      assert(trace.traceId.matches("[0-9a-f]{32}"))
      assert(org.slf4j.MDC.get("traceId") == "outer")
    } finally { org.slf4j.MDC.remove("traceId"); trace.span.end() }
  }
}
