import akka.actor._
import akka.testkit.TestProbe
import org.scalatest.funsuite.AnyFunSuite
import services.Workers._

class WorkersSpec extends AnyFunSuite {
  test("invalid record fails once and worker resumes") {
    val system = ActorSystem("workers")
    try {
      val probe = TestProbe()(system)
      val pool = system.actorOf(Props(new Supervisor(1, Csv)))
      probe.send(pool, Validate(Vector("bad")))
      probe.expectMsgType[Status.Failure]
      probe.send(pool, Validate(Vector("item,42")))
      probe.expectMsg(Checked(Vector("item" -> "42")))
    } finally system.terminate()
  }
}
