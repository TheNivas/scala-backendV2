import org.scalatest.funsuite.AnyFunSuite
import org.testcontainers.containers.{GenericContainer, PostgreSQLContainer}
import org.testcontainers.containers.wait.strategy.Wait
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.test.Helpers._
import java.time.Duration

class ContainersSpec extends AnyFunSuite {
  test("PostgreSQL 16 migrations, Redis 7 filter and Keycloak discovery") {
    assume(sys.env.get("CONTAINERS").contains("true"), "set CONTAINERS=true with Docker Engine")
    val pg = new PostgreSQLContainer[Nothing]("postgres:16")
    val redis = new GenericContainer[Nothing]("redis:7")
    class Keycloak extends GenericContainer[Keycloak]("quay.io/keycloak/keycloak:26.1")
    val kc = new Keycloak
    redis.addExposedPort(6379)
    kc.addExposedPort(8080)
    val secret = services.Opaque.fresh()
    val password = services.Opaque.fresh()
    val realm = play.api.libs.json.Json
      .parse(java.nio.file.Files.readString(java.nio.file.Paths.get("infra/keycloak/realm-export.json")))
      .as[play.api.libs.json.JsObject] ++
      play.api.libs.json.Json.obj(
        "users" -> Seq(
          play.api.libs.json.Json.obj(
            "username" -> "testuser",
            "firstName" -> "Test",
            "lastName" -> "User",
            "email" -> "oidc@example.org",
            "emailVerified" -> true,
            "enabled" -> true,
            "credentials" -> Seq(
              play.api.libs.json.Json.obj("type" -> "password", "value" -> password, "temporary" -> false)
            )
          )
        )
      )
    kc.addEnv("OIDC_CLIENT_SECRET", secret)
    kc.withCopyToContainer(
      org.testcontainers.images.builder.Transferable.of(realm.toString),
      "/opt/keycloak/data/import/realm-export.json"
    )
    kc.setCommand("start-dev", "--import-realm")
    kc.setWaitStrategy(
      Wait
        .forHttp("/realms/platform/.well-known/openid-configuration")
        .forStatusCode(200)
        .withStartupTimeout(Duration.ofMinutes(3))
    )
    try {
      pg.start()
      redis.start()
      kc.start()
      val app = new GuiceApplicationBuilder()
        .configure(
          "slick.dbs.default.db.url" -> pg.getJdbcUrl,
          "slick.dbs.default.db.user" -> pg.getUsername,
          "slick.dbs.default.db.password" -> pg.getPassword,
          "play.evolutions.enabled" -> true,
          "limits.uri" -> s"redis://${redis.getHost}:${redis.getMappedPort(6379)}",
          "oidc.secret" -> secret,
          "oidc.issuer" -> s"http://${kc.getHost}:${kc.getMappedPort(8080)}/realms/platform"
        )
        .build()
      running(app) {
        assert(await(app.injector.instanceOf[domain.Readiness].available()))
        val request = play.api.test.FakeRequest(GET, "/auth/oidc/login").withHeaders("Host" -> "localhost")
        val begun = route(app, request).getOrElse(fail())
        assert(status(begun) == SEE_OTHER)
        val binding = cookies(begun).get("binding").getOrElse(fail())
        val client = java.net.http.HttpClient
          .newBuilder()
          .connectTimeout(Duration.ofSeconds(10))
          .build()
        import java.net.http.{HttpRequest, HttpResponse}
        def builder(url: String) =
          HttpRequest.newBuilder(java.net.URI.create(url)).timeout(Duration.ofSeconds(10))
        val page = client.send(
          builder(redirectLocation(begun).getOrElse(fail())).build(),
          HttpResponse.BodyHandlers.ofString()
        )
        val target = """<form[^>]*action="([^"]+)"""".r
          .findFirstMatchIn(page.body())
          .map(_.group(1).replace("&amp;", "&"))
          .getOrElse(fail("login form missing"))
        import scala.jdk.CollectionConverters._
        val browserCookies =
          page.headers().allValues("set-cookie").asScala.map(_.takeWhile(_ != ';')).mkString("; ")
        require(java.net.URI.create(target).getAuthority == page.uri().getAuthority)
        val form = HttpRequest.BodyPublishers.ofString("username=testuser&password=" + password)
        val response = client.send(
          builder(target)
            .header("Cookie", browserCookies)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(form)
            .build(),
          HttpResponse.BodyHandlers.ofString()
        )
        assert(
          response.statusCode() == 302,
          """class="instruction">([^<]*)<""".r
            .findFirstMatchIn(response.body())
            .map(_.group(1))
            .getOrElse("Keycloak form rejected")
        )
        val url = java.net.URI.create(response.headers().firstValue("location").orElseThrow())
        val callback = play.api.test
          .FakeRequest(GET, url.getRawPath + "?" + url.getRawQuery)
          .withHeaders("Host" -> "localhost")
          .withCookies(binding)
        val done = route(app, callback).getOrElse(fail())
        assert(status(done) == SEE_OTHER)
        val sid = cookies(done).get("sid").getOrElse(fail())
        assert(sid.httpOnly)
        val me =
          play.api.test.FakeRequest(GET, "/auth/oidc/me").withHeaders("Host" -> "localhost").withCookies(sid)
        assert(route(app, me).exists(status(_) == OK))
        assert(route(app, callback).exists(status(_) == UNAUTHORIZED))
        val logout = play.api.test
          .FakeRequest(POST, "/auth/oidc/logout")
          .withHeaders("Host" -> "localhost")
          .withCookies(sid)
        assert(route(app, logout).exists(status(_) == FORBIDDEN))
        assert(
          route(app, logout.withHeaders("Origin" -> "http://localhost:9000")).exists(status(_) == NO_CONTENT)
        )
        assert(route(app, me).exists(status(_) == UNAUTHORIZED))
      }
    } finally { kc.stop(); redis.stop(); pg.stop() }
  }
}
