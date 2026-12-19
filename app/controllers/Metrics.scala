package controllers

import javax.inject._
import play.api.mvc._
import services.Telemetry
import io.prometheus.client.CollectorRegistry
import io.prometheus.client.exporter.common.TextFormat
import java.security.MessageDigest
import scala.concurrent.{Future, ExecutionContext}

@Singleton
class Metrics @Inject() (
    cc: ControllerComponents,
    c: play.api.Configuration,
    guard: services.Resilience,
    jobs: repositories.JobsDao
)(implicit ec: ExecutionContext)
    extends AbstractController(cc) {
  def scrape = Action.async { r =>
    val allowed = for {
      expected <- c.getOptional[String]("metrics.token").filter(_.length >= 32)
      actual <- r.headers.get("Authorization")
    } yield MessageDigest.isEqual(("Bearer " + expected).getBytes("UTF-8"), actual.getBytes("UTF-8"))
    if (!allowed.contains(true)) Future.successful(Forbidden)
    else {
      List("postgres" -> guard.database, "redis" -> guard.redis, "oidc" -> guard.identity).foreach {
        case (name, b) => Telemetry.open.labels(name).set(if (b.breaker.isOpen) 1 else 0)
      }
      jobs.backlog().recover { case scala.util.control.NonFatal(_) => -1L }.map { n =>
        Telemetry.backlog.set(n.toDouble)
        val out = new java.io.StringWriter()
        TextFormat.write004(out, CollectorRegistry.defaultRegistry.metricFamilySamples())
        Ok(out.toString).as(TextFormat.CONTENT_TYPE_004)
      }
    }
  }
}
