package services
import akka.actor._
import akka.testkit.TestProbe
import scala.concurrent.{Future, Promise}
import scala.concurrent.duration._
import org.scalatest.funsuite.AnyFunSuite
import domain.Lease

class JobActorsSpec extends AnyFunSuite {
  test("claim admission counts outstanding claims and drains before stopping") {
    implicit val system: ActorSystem = ActorSystem("claimTest")
    try {
      val client = TestProbe()
      val calls = TestProbe()
      val gate = Promise[Unit]()
      val poller = system.actorOf(Props(new JobPollerActor(2, () => { calls.ref ! "started"; gate.future })))
      client.watch(poller)
      (1 to 10).foreach(_ => client.send(poller, JobPollerActor.Tick))
      client.send(poller, JobPollerActor.Drain)
      calls.expectMsg("started")
      calls.expectMsg("started")
      calls.expectNoMessage(150.millis)
      gate.success(())
      client.expectMsgType[AnyRef]
      client.expectTerminated(poller)
      calls.expectNoMessage(100.millis)
    } finally system.terminate()
  }
  test("same job cannot execute twice while another job runs independently") {
    implicit val system: ActorSystem = ActorSystem("jobTest")
    try {
      val probe = TestProbe()
      val gate = Promise[Unit]()
      val supervisor =
        system.actorOf(Props(new JobSupervisionActor(l => if (l.id == "a") gate.future else Future.unit)))
      def dispatch(id: String) =
        probe.send(supervisor, JobSupervisionActor.ForwardToJob(Lease(id, "IMPORT", "ref", 1, 1)))
      dispatch("a")
      dispatch("a")
      probe.expectMsgType[Status.Failure]
      dispatch("b")
      probe.expectMsg(JobSupervisionActor.Finished)
      gate.success(())
      probe.expectMsg(JobSupervisionActor.Finished)
    } finally system.terminate()
  }
  test("idle entity passivates and the next dispatch creates a fresh entity") {
    implicit val system: ActorSystem = ActorSystem("idleTest")
    try {
      val client = TestProbe()
      val supervisor = system.actorOf(Props(new JobSupervisionActor(_ => Future.unit, 150.millis)))
      val msg = JobSupervisionActor.ForwardToJob(Lease("a", "IMPORT", "ref", 1, 1))
      client.send(supervisor, msg)
      client.expectMsg(JobSupervisionActor.Finished)
      val before = client.lastSender
      client.watch(before)
      client.expectTerminated(before, 3.seconds)
      client.send(supervisor, msg)
      client.expectMsg(JobSupervisionActor.Finished)
      assert(client.lastSender != before)
    } finally system.terminate()
  }
}
