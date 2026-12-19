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
    r.headers
      .get("Authorization")
      .filter(_.startsWith("Bearer "))
      .flatMap(s => tokens.verify(s.drop(7))) match {
      case None => Future.successful(Unauthorized.withHeaders("WWW-Authenticate" -> "Bearer"))
      case Some(id) =>
        roles.grants(id).flatMap { grants =>
          if (grants(permission)) f(Principal(id, grants)) else Future.successful(Forbidden)
        }
    }
}
