package controllers

import javax.inject._
import play.api.mvc._
import play.api.libs.json._
import services._
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class Api @Inject() (
    cc: ControllerComponents,
    auth: Auth,
    access: Access,
    roles: repositories.Roles,
    users: domain.Users
)(implicit ec: ExecutionContext)
    extends AbstractController(cc) {
  private def result(r: Either[Denial, Pair]) = r match {
    case Right(p) =>
      Ok(
        Json.obj(
          "accessToken" -> p.access,
          "refreshToken" -> p.refresh,
          "expiresIn" -> 600,
          "tokenType" -> "Bearer"
        )
      ).withHeaders("Cache-Control" -> "no-store")
    case Left(services.Conflict) => Conflict
    case Left(Invalid)           => Unauthorized
  }
  private def credentials(create: Boolean) = Action.async(parse.json(8192)) { request =>
    def field(k: String) = (request.body \ k).asOpt[String].getOrElse("")
    val email = field("email").trim
    val pw = field("password")
    val name = field("displayName").trim
    if (
      !email.matches("[^ @\\s]+@[^ @\\s]+\\.[^ @\\s]+") || email.length > 254 ||
      pw.length < 12 || pw.getBytes("UTF-8").length > 72 || pw.contains(0.toChar) ||
      (create && (name.isEmpty || name.length > 100))
    ) Future.successful(UnprocessableEntity)
    else if (create) auth.register(email, name, pw).map(result)
    else auth.login(email, pw).map(result)
  }
  def register = credentials(true)
  def login = credentials(false)
  private def token(revoke: Boolean) = Action.async(parse.json(1024)) { request =>
    (request.body \ "refreshToken").asOpt[String].filter(_.matches("[A-Za-z0-9_-]{43}")) match {
      case Some(raw) if revoke => auth.logout(raw).map(_ => NoContent)
      case Some(raw)           => auth.rotate(raw).map(result)
      case None                => Future.successful(BadRequest)
    }
  }
  def refresh = token(false)
  def logout = token(true)
  def me = Action.async { r =>
    access(r, "profile.read") { p =>
      users.byId(p.id).map {
        case Some(u) => Ok(Json.obj("id" -> p.id, "displayName" -> u.displayName))
        case None    => Unauthorized
      }
    }
  }
  def grant(id: java.util.UUID, name: String) = role(id, name, true)
  def revoke(id: java.util.UUID, name: String) = role(id, name, false)
  private def role(id: java.util.UUID, name: String, grant: Boolean) = Action.async { r =>
    access(r, "roles.write")(p =>
      roles.change(p.id, id, name, grant).map(ok => if (ok) NoContent else Forbidden)
    )
  }
}
