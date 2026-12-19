package services

import javax.inject._
import play.api.{Configuration, Environment, Mode}
import play.api.libs.ws._
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration._
import com.nimbusds.jwt.SignedJWT
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.crypto.RSASSAVerifier
import com.nimbusds.jose.jwk.{JWKSet, RSAKey}
import java.time.Instant
import java.net.URLEncoder

@Singleton
class Oidc @Inject() (
    guard: Resilience,
    ws: WSClient,
    c: Configuration,
    env: Environment,
    store: repositories.Sessions
)(implicit ec: ExecutionContext) {
  val origin = c.get[String]("oidc.origin")
  private val issuer = c.get[String]("oidc.issuer")
  val secure = origin.startsWith("https://")
  private val localCompose = c.getOptional[Boolean]("oidc.localCompose").contains(true)
  require(env.mode != Mode.Prod || localCompose || (secure && issuer.startsWith("https://")))
  private val callback = origin + "/auth/oidc/callback"
  private val client = "backend-web"
  private def request(url: String) = {
    require(url.startsWith(issuer + "/"))
    ws.url(if (localCompose) url.replace("http://localhost:8080", "http://keycloak:8080") else url)
      .withFollowRedirects(false)
      .withRequestTimeout(5.seconds)
  }
  private def discovery = guard.read(request(issuer + "/.well-known/openid-configuration").get()).map { r =>
    require(r.status == 200 && (r.json \ "issuer").as[String] == issuer)
    r.json
  }
  private var keys: Option[(Instant, Future[JWKSet])] = None
  private def jwks(url: String, kid: String): Future[JWKSet] = synchronized {
    val now = Instant.now()
    def load() = {
      val f = guard.read(request(url).get()).map { r => require(r.status == 200); JWKSet.parse(r.body) }
      keys = Some(now -> f)
      f
    }
    keys match {
      case Some((at, f))
          if at.plusSeconds(300).isAfter(now) &&
            (at.plusSeconds(5).isAfter(now) || f.value.exists(
              _.toOption.exists(_.getKeyByKeyId(kid) != null)
            )) =>
        f
      case _ => load()
    }
  }
  def begin(binding: String) = discovery.flatMap { meta =>
    val url = (meta \ "authorization_endpoint").as[String]
    require(url.startsWith(issuer + "/"))
    val state = Opaque.fresh()
    val nonce = Opaque.fresh()
    val verifier = Opaque.fresh()
    val query = Map(
      "client_id" -> client,
      "response_type" -> "code",
      "redirect_uri" -> callback,
      "scope" -> "openid",
      "state" -> state,
      "nonce" -> nonce,
      "code_challenge" -> Opaque.digest(verifier),
      "code_challenge_method" -> "S256"
    ).map { case (k, v) => k + "=" + URLEncoder.encode(v, "UTF-8") }.mkString("&")
    store.begin(Opaque.digest(state), Opaque.digest(binding), nonce, verifier).map(_ => url + "?" + query)
  }
  def finish(binding: String, state: String, code: String): Future[String] = for {
    tx <- store.take(Opaque.digest(state), Opaque.digest(binding))
    (nonce, verifier) = tx.getOrElse(throw new IllegalArgumentException())
    meta <- discovery
    response <- guard.identity(
      request((meta \ "token_endpoint").as[String]).post(
        Map(
          "code" -> Seq(code),
          "grant_type" -> Seq("authorization_code"),
          "client_id" -> Seq(client),
          "code_verifier" -> Seq(verifier),
          "redirect_uri" -> Seq(callback),
          "client_secret" -> Seq(c.get[String]("oidc.secret"))
        )
      )
    )
    if response.status == 200
    jwt = SignedJWT.parse((response.json \ "id_token").as[String])
    kid = jwt.getHeader.getKeyID
    if kid != null && jwt.getHeader.getAlgorithm == JWSAlgorithm.RS256
    set <- jwks((meta \ "jwks_uri").as[String], kid)
    if jwt.verify(new RSASSAVerifier(set.getKeyByKeyId(kid).toRSAKey))
    claims = jwt.getJWTClaimsSet
    if claims.getIssuer == issuer && claims.getAudience.contains(client) &&
      Option(claims.getStringClaim("azp")).fold(claims.getAudience.size == 1)(_ == client) &&
      claims.getStringClaim("nonce") == nonce && claims.getExpirationTime.toInstant.isAfter(Instant.now()) &&
      !claims.getIssueTime.toInstant.isAfter(Instant.now().plusSeconds(30)) &&
      Option(claims.getNotBeforeTime).forall(
        !_.toInstant.isAfter(Instant.now())
      ) && claims.getSubject.nonEmpty
    raw = Opaque.fresh()
    _ <- store.open(issuer, claims.getSubject, Opaque.digest(raw))
  } yield raw
}
