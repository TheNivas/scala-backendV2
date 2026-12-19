package services

import akka.actor._
import akka.pattern.{ask, pipe, gracefulStop}
import akka.util.Timeout
import javax.inject._
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration._
import play.api.inject.ApplicationLifecycle

object Workers {
  final case class Validate(lines: Vector[String]) {
    override def toString = s"Validate(${lines.size})"
  }
  final case class Checked(rows: Vector[(String, String)])
  trait WorkHandler { def apply(task: Validate): Checked }
  object Csv extends WorkHandler {
    def apply(task: Validate) = Checked(task.lines.map { line =>
      line.stripSuffix("\r").split(",", -1) match {
        case Array(k, v)
            if k.matches("[A-Za-z0-9_]{1,64}") && v.length <= 512 &&
              !v.exists(c => c.isControl || c == '"' || c == '\ufffd') =>
          k -> v
        case _ => throw new IllegalArgumentException("invalid CSV record")
      }
    })
  }
  private class Worker(handler: WorkHandler) extends Actor {
    def receive: Receive = { case t: Validate =>
      Telemetry.counts.labels("worker_batch").inc()
      val reply = sender()
      try reply ! handler(t)
      catch {
        case scala.util.control.NonFatal(e) =>
          reply ! Status.Failure(e)
          throw e
      }
    }
  }
  class Supervisor(size: Int, handler: WorkHandler) extends Actor {
    require(size > 0 && size <= 32)
    private def spawn() =
      context.watch(context.actorOf(Props(new Worker(handler)).withMailbox("worker-mailbox")))
    private var workers = Vector.fill(size)(spawn())
    private var cursor = 0
    override val supervisorStrategy = OneForOneStrategy(3, 1.minute) {
      case _: IllegalArgumentException => SupervisorStrategy.Resume
      case _: IllegalStateException    => SupervisorStrategy.Stop
      case _: Exception                => SupervisorStrategy.Restart
    }
    def receive: Receive = {
      case Terminated(ref) => workers = workers.map(w => if (w == ref) spawn() else w)
      case task: Validate =>
        workers(cursor).forward(task)
        cursor = (cursor + 1) % size
    }
  }
}
@Singleton
class Workers @Inject() (system: ActorSystem, life: ApplicationLifecycle)(implicit ec: ExecutionContext) {
  import Workers._
  private implicit val timeout: Timeout = Timeout(3.seconds)
  private val pool = system.actorOf(Props(new Supervisor(4, Csv)).withMailbox("worker-mailbox"))
  life.addStopHook(() => gracefulStop(pool, 5.seconds).map(_ => ()))
  def check(lines: Vector[String]): Future[Checked] = (pool ? Validate(lines)).mapTo[Checked]
  def deliver(lines: Vector[String], target: ActorRef): Unit = { check(lines).pipeTo(target); () }
}
