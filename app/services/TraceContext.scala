package services
import io.opentelemetry.api.trace.{Span, SpanKind}
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.Context
import io.opentelemetry.context.propagation.TextMapGetter
import play.api.mvc.Headers
import org.slf4j.MDC
import scala.concurrent.ExecutionContext
import scala.jdk.CollectionConverters._
import scala.util.Using
final case class TraceContext(traceId: String, spanId: String, context: Context, span: Span) {
  def header = s"00-$traceId-$spanId-${span.getSpanContext.getTraceFlags.asHex()}"
  def scoped[A](body: => A): A = {
    val previous = MDC.getCopyOfContextMap
    try {
      MDC.put("traceId", traceId)
      MDC.put("spanId", spanId)
      Using.resource(context.makeCurrent())(_ => body)
    } finally if (previous == null) MDC.clear() else MDC.setContextMap(previous)
  }
}
object TraceContext {
  private val getter = new TextMapGetter[Headers] {
    def keys(h: Headers): java.lang.Iterable[String] = h.keys.asJava
    def get(h: Headers, k: String): String = h.get(k).orNull
  }
  private def randomId = java.util.UUID.randomUUID().toString.replace("-", "")
  def start(headers: Headers, name: String = "platform.request"): TraceContext = {
    val parent = W3CTraceContextPropagator.getInstance.extract(Context.current(), headers, getter)
    val span = Telemetry.tracer
      .spanBuilder(name)
      .setParent(parent)
      .setSpanKind(if (name == "platform.request") SpanKind.SERVER else SpanKind.INTERNAL)
      .startSpan()
    val sc = span.getSpanContext
    val inherited = Span.fromContext(parent).getSpanContext
    val tid = if (sc.isValid) sc.getTraceId else if (inherited.isValid) inherited.getTraceId else randomId
    val sid = if (sc.isValid && sc.getSpanId != inherited.getSpanId) sc.getSpanId else randomId.take(16)
    TraceContext(tid, sid, parent.`with`(span), span)
  }
}
final class MdcPropagatingExecutionContext(delegate: ExecutionContext, trace: TraceContext)
    extends ExecutionContext {
  def execute(task: Runnable): Unit = delegate.execute(() => trace.scoped(task.run()))
  def reportFailure(t: Throwable): Unit = delegate.reportFailure(t)
}
