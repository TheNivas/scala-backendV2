package services

import akka.actor.ActorSystem
import akka.pattern.{CircuitBreaker, after}
import javax.inject._
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration._
import scala.util.control.NonFatal
import java.util.concurrent.{Semaphore, RejectedExecutionException}

final class Boundary(
    system: ActorSystem,
    slots: Int,
    failures: Int,
    timeout: FiniteDuration,
    reset: FiniteDuration
)(implicit ec: ExecutionContext) {
  private val permits = new Semaphore(slots)
  val breaker = new CircuitBreaker(system.scheduler, failures, timeout, reset)
  def apply[A](call: => Future[A]): Future[A] = breaker.withCircuitBreaker {
    if (!permits.tryAcquire()) Future.failed(new RejectedExecutionException())
    else {
      val underlying =
        try call
        catch { case NonFatal(e) => Future.failed(e) }
      underlying.andThen { case _ => permits.release() }
    }
  }
}
@Singleton
class Resilience @Inject() (system: ActorSystem)(implicit ec: ExecutionContext) {
  val redis = new Boundary(system, 16, 5, 1200.millis, 10.seconds)
  val database = new Boundary(system, 4, 3, 4.seconds, 10.seconds)
  val identity = new Boundary(system, 8, 4, 6.seconds, 15.seconds)
  def read[A](call: => Future[A]): Future[A] = {
    def attempt(n: Int): Future[A] = identity(call).recoverWith {
      case _: java.io.IOException if n < 2 =>
        val delay = ((100 << n) + scala.util.Random.nextInt(100)).millis
        after(delay, system.scheduler)(attempt(n + 1))
    }
    attempt(0)
  }
}
