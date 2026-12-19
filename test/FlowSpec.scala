import org.scalatest.funsuite.AnyFunSuite
import akka.actor.ActorSystem
import akka.stream.testkit.scaladsl.{TestSink, TestSource}

class FlowSpec extends AnyFunSuite {
  test("downstream demand controls CSV rendering and cancellation propagates") {
    implicit val system: ActorSystem = ActorSystem("demand")
    try {
      val (in, out) = TestSource
        .probe[String]
        .map(v => domain.Jobs.csv("k", v))
        .toMat(TestSink.probe[String])(akka.stream.scaladsl.Keep.both)
        .run()
      out.request(1)
      in.sendNext(" =formula")
      out.expectNext("k,' =formula\r\n")
      out.cancel()
      in.expectCancellation()
    } finally system.terminate()
  }
}
