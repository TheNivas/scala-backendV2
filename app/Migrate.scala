import play.api.inject.guice.GuiceApplicationBuilder
import play.api.{Mode, Environment}
import scala.concurrent.ExecutionContext
import scala.util.{Success, Failure}

object Migrate {
  def main(args: Array[String]): Unit = {
    try {
      val app = new GuiceApplicationBuilder()
        .in(Mode.Prod)
        .configure(
          "play.evolutions.enabled" -> true,
          "play.evolutions.autoApply" -> true,
          "play.evolutions.autoApplyDowns" -> false,
          "jobs.enabled" -> false
        )
        .build()
      app
        .stop()
        .onComplete {
          case Success(_) => sys.exit(0)
          case Failure(_) => sys.exit(1)
        }(ExecutionContext.global)
    } catch {
      case scala.util.control.NonFatal(_) =>
        System.err.println("Migration failed. Check database connectivity and schema state.")
        sys.exit(1)
    }
  }
}
