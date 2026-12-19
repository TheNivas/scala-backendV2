package services

import akka.actor.{ActorSystem, Props}
import akka.pattern.ask
import akka.stream._
import akka.stream.scaladsl._
import akka.util.ByteString
import domain.Lease
import javax.inject._
import play.api.inject.ApplicationLifecycle
import repositories.JobsDao
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration._
import scala.util.{Success, Failure}
import scala.util.control.NonFatal

@Singleton
class Runner @Inject() (
    db: JobsDao,
    storage: UploadStorage,
    s3: S3Transfers,
    workers: Workers,
    system: ActorSystem,
    life: ApplicationLifecycle,
    config: play.api.Configuration
)(implicit ec: ExecutionContext, mat: Materializer) {
  private val parallelism = config.get[Int]("jobs.parallelism")
  require(parallelism >= 1 && parallelism <= 8)
  private val shutdown = KillSwitches.shared("shutdown")
  def rows(ref: String) = Source
    .unfoldAsync(0L)(n =>
      db.rows(ref, n).map { batch =>
        Option.when(batch.nonEmpty)((n + batch.size, batch))
      }
    )
    .mapConcat(_.toList)
  private def process(l: Lease): Future[Unit] = {
    val started = System.nanoTime()
    val trace = TraceContext.start(play.api.mvc.Headers(), "platform.job")
    val traced = new MdcPropagatingExecutionContext(ec, trace)
    val cancel = KillSwitches.shared(l.id)
    val timer = system.scheduler.scheduleWithFixedDelay(5.seconds, 5.seconds)(new Runnable {
      def run(): Unit = db.heartbeat(l).foreach { n =>
        if (n == 0) cancel.abort(new IllegalStateException("lost lease"))
      }
    })
    val records =
      if (l.kind == "EXPORT") rows(l.ref)
      else {
        storage
          .read(l.ref)
          .via(Framing.delimiter(ByteString("\n"), 4096, allowTruncation = true))
          .map(_.utf8String)
          .groupedWithin(250, 250.millis)
          .mapAsync(4)(batch => workers.check(batch.toVector))
          .mapConcat(_.rows.toList)
      }
    records
      .via(shutdown.flow)
      .via(cancel.flow)
      .buffer(64, OverflowStrategy.backpressure)
      .zipWithIndex
      .groupedWithin(500, 500.millis)
      .mapAsync(3) { batch =>
        db.writeBatch(l, batch.head._2, batch.map(_._1).toVector).map(end => (end, batch.size))
      }
      .mapAsync(1) { case (end, count) =>
        db.updateProgress(l, end).map(_ => Telemetry.counts.labels("records").inc(count.toDouble))
      }
      .runWith(Sink.ignore)
      .transformWith { outcome =>
        trace.span.end()
        timer.cancel()
        Telemetry.jobs
          .labels(l.kind, if (outcome.isSuccess) "success" else "failure")
          .observe((System.nanoTime() - started) / 1e9)
        Telemetry.event(
          play.api.libs.json.Json.obj("jobId" -> l.id, "attempt" -> l.attempt, "success" -> outcome.isSuccess)
        )
        outcome match {
          case Success(_) => db.finish(l, true)
          case Failure(_: java.sql.SQLTransientException | _: java.util.concurrent.TimeoutException) =>
            db.finish(l, false, true)
          case Failure(_) => db.finish(l, false)
        }
      }(traced)
      .map(_ => ())
  }
  private val supervisor =
    system.actorOf(Props(new JobSupervisionActor(process)).withMailbox("worker-mailbox"))
  def poll(): Future[Unit] = db
    .claim()
    .flatMap {
      case Some(l) if l.attempt > 3 => db.finish(l, false).map(_ => ())
      case Some(l) => (supervisor ? JobSupervisionActor.ForwardToJob(l))(12.hours).map(_ => ())
      case None    => Future.successful(())
    }
    .recover { case NonFatal(_) => Telemetry.counts.labels("job_poll_failed").inc() }
  if (config.get[Boolean]("jobs.enabled")) {
    val poller =
      system.actorOf(Props(new JobPollerActor(parallelism, () => poll())).withMailbox("worker-mailbox"))
    val tick = system.scheduler.scheduleWithFixedDelay(1.second, 500.millis, poller, JobPollerActor.Tick)
    val cleanup = system.scheduler.scheduleWithFixedDelay(1.minute, 30.minutes)(new Runnable {
      def run(): Unit = { db.cleanup(); s3.cleanup(); () }
    })
    life.addStopHook { () =>
      tick.cancel()
      cleanup.cancel()
      (poller ? JobPollerActor.Drain)(45.seconds).map(_ => ())
    }
  }
}
