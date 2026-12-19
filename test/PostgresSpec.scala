import domain._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.funsuite.AnyFunSuite
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.test.Helpers._
import java.time.Instant
import java.util.UUID

class PostgresSpec extends AnyFunSuite {
  test("migrate PostgreSQL and enforce unique normalized accounts") {
    val pg = EmbeddedPostgres.builder().start()
    try {
      val app = new GuiceApplicationBuilder().configure(
        "play.filters.disabled" -> Seq("controllers.Throttle"),
        "jwt.key" -> java.util.Base64.getEncoder.encodeToString(services.Opaque.fresh().getBytes("UTF-8")),
        "slick.dbs.default.db.url" -> pg.getJdbcUrl("postgres", "postgres"),
        "play.evolutions.enabled" -> true).build()
      running(app) {
        val dao = app.injector.instanceOf[Users]
        val now = Instant.now()
        val u = User(UUID.randomUUID(), " A@Example.org ", "A", None, now, now)
        assert(await(app.injector.instanceOf[Readiness].available()))
        assert(await(dao.create(u)).isRight)
        assert(await(dao.create(u.copy(id = UUID.randomUUID(), email = "a@example.org"))) == Left(DuplicateEmail))
        assert(await(dao.byEmail(u.email)).exists(_.id == u.id))
        assert(await(dao.page(0, 10)).size == 1)
        val store = app.injector.instanceOf[repositories.Refresh]
        val roles = app.injector.instanceOf[repositories.Roles]
        assert(await(roles.grants(u.id)) == Set("profile.read","jobs.own"))
        assert(!await(roles.change(u.id,u.id,"admin",true)))
        assert(!await(roles.change(u.id,UUID.randomUUID(),"operator",true)))
        val sessions = app.injector.instanceOf[repositories.Sessions]
        await(sessions.begin("state","browser","nonce","verifier"))
        assert(await(sessions.take("state","other")).isEmpty)
        assert(await(sessions.take("state","browser")).nonEmpty)
        assert(await(sessions.take("state","browser")).isEmpty)
        await(sessions.open("issuer","subject","key"))
        assert(await(sessions.lookup("key")).nonEmpty)
        await(sessions.end("key"))
        assert(await(sessions.lookup("key")).isEmpty)
        await(store.start(u.id,"original"))
        val a = store.consume("original",Some("a"))
        val b = store.consume("original",Some("b"))
        assert(List(await(a),await(b)).flatten == List(u.id))
        assert(await(store.consume("a",Some("c"))).isEmpty)
        assert(await(store.consume("b",Some("d"))).isEmpty)
        import play.api.libs.json.Json
        import play.api.test.FakeRequest
        val credentials = Json.obj("email" -> "b@example.org","displayName" -> "B","password" -> services.Opaque.fresh())
        def post(endpoint: String, data: play.api.libs.json.JsValue) =
          route(app, FakeRequest(POST, "/api/v1/auth/" + endpoint).withHeaders("Host" -> "localhost")
            .withJsonBody(data)).getOrElse(fail(endpoint))
        assert(status(post("register",credentials)) == OK)
        val login = post("login",credentials)
        assert(status(login) == OK)
        val body = contentAsJson(login)
        val bearer = "Bearer " + (body \ "accessToken").as[String]
        assert(route(app,FakeRequest(GET,"/api/v1/me").withHeaders("Host" -> "localhost",
          "Authorization" -> bearer)).exists(status(_) == OK))
        val refresh = Json.obj("refreshToken" -> (body \ "refreshToken").as[String])
        val rotated = post("refresh", refresh)
        assert(status(rotated) == OK)
        val replacement = Json.obj("refreshToken" -> (contentAsJson(rotated) \ "refreshToken").as[String])
        assert(status(post("logout",replacement)) == NO_CONTENT)
        assert(status(post("refresh",replacement)) == UNAUTHORIZED)
      }
    } finally pg.close()
  }
}
