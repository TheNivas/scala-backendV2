package controllers

import javax.inject._
import play.api.mvc._
import play.api.libs.json.Json

@Singleton
class Health @Inject() (cc: ControllerComponents, probe: domain.Readiness) extends AbstractController(cc) {
  def live = Action { Ok(Json.obj("status" -> "UP")) }
  def ready = Action.async {
    probe
      .available()
      .map { up =>
        if (up) Ok(Json.obj("status" -> "READY")) else ServiceUnavailable(Json.obj("status" -> "DOWN"))
      }(cc.executionContext)
  }
}
