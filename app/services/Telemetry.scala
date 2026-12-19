package services

import io.prometheus.client._
import io.prometheus.client.hotspot.DefaultExports
import io.opentelemetry.api.GlobalOpenTelemetry
import play.api.libs.json.Json

object Telemetry {
  DefaultExports.initialize()
  val tracer = GlobalOpenTelemetry.getTracer("platform")
  private val logger = play.api.Logger("platform.events")
  val http =
    Histogram.build().name("platform_http_seconds").help("Response latency").labelNames("status").register()
  val jobs = Histogram
    .build()
    .name("platform_job_seconds")
    .help("Attempt duration")
    .labelNames("kind", "outcome")
    .register()
  val counts =
    Counter.build().name("platform_events_total").help("Platform event counts").labelNames("event").register()
  val open =
    Gauge.build().name("platform_breaker_open").help("Circuit open").labelNames("dependency").register()
  val backlog = Gauge.build().name("platform_queued").help("Pending jobs").register()
  def event(fields: play.api.libs.json.JsObject): Unit = logger.info(Json.stringify(fields))
}
