package controllers

import javax.inject._
import play.api.mvc._
import akka.stream.Materializer
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success}

@Singleton
class Throttle @Inject() (guard: services.Resilience, limits: services.Limits, tokens: services.Tokens)(
    implicit
    val mat: Materializer,
    ec: ExecutionContext
) extends Filter {
  def apply(next: RequestHeader => Future[Result])(r: RequestHeader): Future[Result] = {
    val auth = r.path.startsWith("/auth/") || r.path.startsWith("/api/v1/auth/")
    if (!auth && !r.path.startsWith("/api/")) next(r)
    else {
      val key =
        if (auth) r.remoteAddress
        else
          r.headers
            .get("Authorization")
            .filter(_.startsWith("Bearer "))
            .flatMap(v => tokens.verify(v.drop(7)))
            .fold(r.remoteAddress)(_.toString)
      guard.redis(limits.take(if (auth) "auth" else "api", key)).transformWith {
        case Success(0L) => next(r)
        case Success(seconds) =>
          Future.successful(Results.TooManyRequests.withHeaders("Retry-After" -> seconds.toString))
        case Failure(_) =>
          services.Telemetry.counts.labels("redis_failed").inc();
          Future.successful(Results.ServiceUnavailable)
      }
    }
  }
}
