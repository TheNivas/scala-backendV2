package controllers

import javax.inject._
import java.util.UUID
import play.api.mvc._
import scala.concurrent.{ExecutionContext, Future}

case class Principal(id: UUID, permissions: Set[String]) {
  def manages = permissions("jobs.manage.all")
  def readsAll = manages || permissions("jobs.read.all")
}
@Singleton
class Access @Inject() (tokens: services.Tokens, roles: repositories.Roles)(implicit ec: ExecutionContext)
    extends Results {
  def apply(r: RequestHeader, permission: String)(f: Principal => Future[Result]): Future[Result] =
    check(r, permission).flatMap(_.fold(Future.successful, f))

  def check(r: RequestHeader, permission: String): Future[Either[Result, Principal]] =
    r.headers
      .get("Authorization")
      .filter(_.startsWith("Bearer "))
      .flatMap(s => tokens.verify(s.drop(7))) match {
      case None => Future.successful(Left(Unauthorized.withHeaders("WWW-Authenticate" -> "Bearer")))
      case Some(id) =>
        roles.grants(id).map { grants =>
          if (grants(permission)) Right(Principal(id, grants)) else Left(Forbidden)
        }
    }
}
