package controllers

import javax.inject._
import play.api.mvc._
import play.api.libs.json._
import services._
import ApiDtos._
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class Api @Inject() (
    cc: ControllerComponents,
    auth: Auth,
    devices: RedisSessionService,
    access: AuthorizationAction,
    roles: repositories.Roles,
    users: domain.Users
)(implicit ec: ExecutionContext)
    extends AbstractController(cc) {
  private def result(r: Either[Denial, Pair]) = r match {
    case Right(p) =>
      Ok(Json.toJson(TokenPair(p.access, p.refresh))).withHeaders("Cache-Control" -> "no-store")
    case Left(services.Conflict) => Conflict
    case Left(Invalid)           => Unauthorized
  }
  private def credentials(create: Boolean) = Action.async(parse.json(8192)) { request =>
    request.body
      .validate[Credentials]
      .fold(
        _ => Future.successful(UnprocessableEntity),
        dto => {
          val email = dto.email.trim
          val pw = dto.password
          val name = dto.displayName.getOrElse("").trim
          if (
            !email.matches("[^ @\\s]+@[^ @\\s]+\\.[^ @\\s]+") || email.length > 254 ||
            pw.length < 12 || pw.getBytes("UTF-8").length > 72 || pw.contains(0.toChar) ||
            (create && (name.isEmpty || name.length > 100))
          ) Future.successful(UnprocessableEntity)
          else if (create) auth.register(email, name, pw).map(result)
          else auth.login(email, pw).map(result)
        }
      )
  }
  def register = credentials(true)
  def login = credentials(false)
  private def token(revoke: Boolean) = Action.async(parse.json(1024)) { request =>
    request.body
      .validate[RefreshToken]
      .fold(
        _ => Future.successful(BadRequest),
        dto => {
          val raw = dto.refreshToken
          if (!raw.matches("[A-Za-z0-9_-]{43}")) Future.successful(BadRequest)
          else if (revoke) auth.logout(raw).map(_ => NoContent)
          else auth.rotate(raw).map(result)
        }
      )
  }
  def sessions = Action.async(parse.empty) { r =>
    access.authorized(r, domain.Privilege.Profile) { p =>
      devices
        .list(p.id)
        .map(ids =>
          Ok(Json.toJson(ids.map(id => ApiDtos.Session(id, id == p.sid))))
            .withHeaders("Cache-Control" -> "no-store")
        )
    }
  }
  def revokeSession(id: java.util.UUID) = Action.async(parse.empty) { r =>
    access.authorized(r, domain.Privilege.Profile) { p =>
      auth.revoke(p.id, id).map(ok => if (ok) NoContent else NotFound)
    }
  }
  def refresh = token(false)
  def logout = token(true)
  def me = Action.async { r =>
    access.authorized(r, domain.Privilege.Profile) { p =>
      users.byId(p.id).map {
        case Some(u) => Ok(Json.toJson(Profile(p.id, u.displayName)))
        case None    => Unauthorized
      }
    }
  }
  def grant(id: java.util.UUID, name: String) = role(id, name, true)
  def revoke(id: java.util.UUID, name: String) = role(id, name, false)
  private def role(id: java.util.UUID, name: String, grant: Boolean) = Action.async { r =>
    access.authorized(r, domain.Privilege.RolesWrite)(p =>
      roles.change(p.id, id, name, grant).map(ok => if (ok) NoContent else Forbidden)
    )
  }
}
