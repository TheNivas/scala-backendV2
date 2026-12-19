package controllers

import javax.inject._
import play.api.mvc._
import play.api.libs.json.Json

@Singleton
class Health @Inject()(cc: ControllerComponents) extends AbstractController(cc) {
  def live = Action { Ok(Json.obj("status" -> "UP")) }
  def ready = Action { Ok(Json.obj("status" -> "READY")) }
}
