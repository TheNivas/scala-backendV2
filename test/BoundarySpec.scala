import org.scalatest.funsuite.AnyFunSuite
import akka.actor.ActorSystem
import scala.concurrent.{Future, Promise, Await}
import scala.concurrent.duration._
import scala.concurrent.ExecutionContext.Implicits.global

class BoundarySpec extends AnyFunSuite {
  test("breaker opens, rejects, probes and closes") {
    val system = ActorSystem("circuit")
    try {
      val b = new services.Boundary(system, 1, 1, 1.second, 500.millis)
      val half = Promise[Unit]()
      val closed = Promise[Unit]()
      b.breaker.onHalfOpen(half.trySuccess(())).onClose(closed.trySuccess(()))
      Await.ready(b(Future.failed(new java.io.IOException())), 2.seconds)
      intercept[akka.pattern.CircuitBreakerOpenException](Await.result(b(Future.successful(1)), 2.seconds))
      Await.result(half.future, 3.seconds)
      assert(Await.result(b(Future.successful(2)), 2.seconds) == 2)
      Await.result(closed.future, 2.seconds)
    } finally system.terminate()
  }
}
