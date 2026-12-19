package controllers
import javax.inject._
import java.util.UUID
import play.api.mvc._
import scala.concurrent.{ExecutionContext, Future}
import domain.Privilege
case class Principal(id: UUID, permissions: Set[Privilege], sid: UUID) {
  def manages = permissions(Privilege.Manage)
  def readsAll = manages || permissions(Privilege.ReadAll)
}
@Singleton
class AuthenticatedAction @Inject() (
    tokens: services.Tokens,
    sessions: services.RedisSessionService,
    roles: repositories.Roles
)(implicit
    ec: ExecutionContext
) extends Results {
  def apply(r: RequestHeader): Future[Either[Result, Principal]] = r.headers
    .get("Authorization")
    .filter(_.startsWith("Bearer "))
    .flatMap(v => tokens.identity(v.drop(7))) match {
    case None => Future.successful(Left(Unauthorized.withHeaders("WWW-Authenticate" -> "Bearer")))
    case Some(id) =>
      sessions
        .active(id)
        .flatMap[Either[Result, Principal]] {
          case false => Future.successful(Left(Unauthorized.withHeaders("WWW-Authenticate" -> "Bearer")))
          case true  => roles.privileges(id.owner).map(ps => Right(Principal(id.owner, ps, id.sid)))
        }
        .recover { case scala.util.control.NonFatal(_) => Left(ServiceUnavailable) }
  }
}
@Singleton
class AuthorizationAction @Inject() (authenticated: AuthenticatedAction)(implicit ec: ExecutionContext)
    extends Results {
  def checkAnyPermission(r: RequestHeader, allowed: Set[Privilege]) =
    authenticated(r).map(_.filterOrElse(p => allowed.exists(p.permissions), Forbidden))
  def checkUserPermission(r: RequestHeader, p: Privilege) = checkAnyPermission(r, Set(p))
  def authorized(r: RequestHeader, p: Privilege)(f: Principal => Future[Result]) =
    checkUserPermission(r, p).flatMap(_.fold(Future.successful, f))
}
