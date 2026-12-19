package services

import akka.actor._
import akka.pattern.pipe
import domain.Lease
import scala.concurrent.Future
import scala.concurrent.duration._
import scala.util.control.NonFatal

object JobSupervisionActor {
  final case class ForwardToJob(lease: Lease)
  private[services] case object Finished
  private[services] case class Passivate(epoch: Long)
}
final class JobSupervisionActor(run: Lease => Future[Unit], idle: FiniteDuration = 30.seconds) extends Actor {
  import JobSupervisionActor._
  private var entities = Map.empty[String, ActorRef]
  private var epochs = Map.empty[ActorRef, Long]
  override val supervisorStrategy = OneForOneStrategy() { case NonFatal(_) => SupervisorStrategy.Stop }
  def receive: Receive = {
    case msg @ ForwardToJob(lease) =>
      val ref = entities.getOrElse(
        lease.id, {
          val child =
            context.watch(context.actorOf(Props(new JobEntityActor(run, idle)).withMailbox("worker-mailbox")))
          entities += lease.id -> child
          child
        }
      )
      epochs += ref -> (epochs.getOrElse(ref, 0L) + 1)
      ref.forward(msg)
    case Passivate(n) if epochs.get(sender()).contains(n) =>
      val ref = sender()
      entities = entities.filterNot(_._2 == ref)
      ref ! PoisonPill
    case Passivate(_)    => ()
    case Terminated(ref) => epochs -= ref; entities = entities.filterNot(_._2 == ref)
  }
}
final class JobEntityActor(run: Lease => Future[Unit], idle: FiniteDuration) extends Actor {
  private var epoch = 0L
  import JobSupervisionActor._
  import context.dispatcher
  def receive: Receive = {
    case ForwardToJob(l) =>
      epoch += 1
      context.setReceiveTimeout(Duration.Undefined)
      val reply = sender()
      context.become(busy(reply))
      Future.unit.flatMap(_ => run(l)).map(_ => Finished).pipeTo(self)
    case ReceiveTimeout => context.parent ! Passivate(epoch)
  }
  private def busy(reply: ActorRef): Receive = {
    case ForwardToJob(_) => epoch += 1; sender() ! Status.Failure(new IllegalStateException("job busy"))
    case result @ (Finished | Status.Failure(_)) =>
      reply ! result
      context.become(receive)
      context.setReceiveTimeout(idle)
  }
}
object JobPollerActor {
  case object Tick
  case object Drain
  private case object Done
}
final class JobPollerActor(limit: Int, poll: () => Future[Unit]) extends Actor {
  import JobPollerActor._
  import context.dispatcher
  require(limit > 0)
  private var inFlightClaims = 0
  private var draining = Option.empty[ActorRef]
  private def drained(): Unit =
    if (inFlightClaims == 0) draining.foreach { ref => ref ! Done; context.stop(self) }
  def receive: Receive = {
    case Tick if draining.isEmpty && inFlightClaims < limit =>
      inFlightClaims += 1
      Future.unit.flatMap(_ => poll()).map(_ => Done).pipeTo(self)
    case Tick                     => ()
    case Done | Status.Failure(_) => inFlightClaims -= 1; drained()
    case Drain                    => draining = Some(sender()); drained()
  }
}
