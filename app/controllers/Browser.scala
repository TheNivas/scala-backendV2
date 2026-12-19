package controllers

import javax.inject._
import play.api.mvc._
import services.{Oidc, Opaque}
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

@Singleton
class Browser @Inject() (cc: ControllerComponents, oidc: Oidc, store: repositories.Sessions)(implicit
    ec: ExecutionContext
) extends AbstractController(cc) {
  private def cookie(name: String, value: String, ttl: Int) =
    Cookie(
      name,
      value,
      Some(ttl),
      secure = oidc.secure,
      httpOnly = true,
      sameSite = Some(Cookie.SameSite.Lax)
    )
  def login = Action.async {
    val binding = Opaque.fresh()
    oidc
      .begin(binding)
      .map(url =>
        Redirect(url)
          .withCookies(cookie("binding", binding, 300))
          .withHeaders("Cache-Control" -> "no-store")
      )
      .recover { case NonFatal(_) => ServiceUnavailable }
  }
  def callback = Action.async { r =>
    (for {
      b <- r.cookies.get("binding")
      s <- r.getQueryString("state")
      code <- r.getQueryString("code")
    } yield oidc
      .finish(b.value, s, code)
      .map(raw =>
        Redirect("/auth/oidc/me")
          .withCookies(cookie("sid", raw, 28800), cookie("binding", "", 0))
          .withHeaders("Referrer-Policy" -> "no-referrer", "Cache-Control" -> "no-store")
      )
      .recover { case NonFatal(_) => Unauthorized }).getOrElse(Future.successful(BadRequest))
  }
  def me = Action.async { r =>
    r.cookies
      .get("sid")
      .map(c =>
        store.lookup(Opaque.digest(c.value)).map {
          case Some(id) =>
            Ok(play.api.libs.json.Json.obj("id" -> id)).withHeaders("Cache-Control" -> "no-store")
          case None => Unauthorized
        }
      )
      .getOrElse(Future.successful(Unauthorized))
  }
  def logout = Action.async { r =>
    if (!r.headers.get("Origin").contains(oidc.origin)) Future.successful(Forbidden)
    else
      store
        .end(Opaque.digest(r.cookies.get("sid").fold("")(_.value)))
        .map(_ => NoContent.withCookies(cookie("sid", "", 0)))
  }
}
