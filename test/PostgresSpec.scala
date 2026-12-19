import domain._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.funsuite.AnyFunSuite
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.test.Helpers._
import java.time.Instant
import java.util.UUID

class PostgresSpec extends AnyFunSuite {
  test("migrate PostgreSQL and enforce unique normalized accounts") {
    val cache = new TestRedis
    val pg = EmbeddedPostgres.builder().start()
    try {
      val app = new GuiceApplicationBuilder()
        .configure(
          "limits.uri" -> cache.uri,
          "sessions.maxDevices" -> 2,
          "play.filters.disabled" -> Seq("controllers.Throttle"),
          "jobs.enabled" -> false,
          "jwt.key" -> java.util.Base64.getEncoder.encodeToString(services.Opaque.fresh().getBytes("UTF-8")),
          "slick.dbs.default.db.url" -> pg.getJdbcUrl("postgres", "postgres"),
          "play.evolutions.enabled" -> true
        )
        .build()
      running(app) {
        val dao = app.injector.instanceOf[Users]
        val now = Instant.now()
        val u = User(UUID.randomUUID(), " A@Example.org ", "A", None, now, now)
        assert(await(app.injector.instanceOf[Readiness].available()))
        assert(await(dao.create(u)).isRight)
        assert(
          await(dao.create(u.copy(id = UUID.randomUUID(), email = "a@example.org"))) == Left(DuplicateEmail)
        )
        assert(await(dao.byEmail(u.email)).exists(_.id == u.id))
        assert(await(dao.page(0, 10)).size == 1)
        val store = app.injector.instanceOf[repositories.Refresh]
        val jobs = app.injector.instanceOf[repositories.JobsDao]
        val owner = u.id.toString
        val ref = UUID.randomUUID().toString
        val job = await(jobs.enqueue(owner, "IMPORT", ref, "key")).getOrElse(fail())
        assert(await(jobs.enqueue(owner, "IMPORT", ref, "key")).contains(job))
        val claims = List(jobs.claim(), jobs.claim()).map(f => await(f)).flatten
        assert(claims.size == 1)
        val lease = claims.head
        assert(await(jobs.change(UUID.randomUUID().toString, false, job, false)) == 0)
        await(jobs.write(lease, 0, Vector("a" -> "v")))
        await(jobs.write(lease, 0, Vector("a" -> "v")))
        assert(await(jobs.rows(job, 0)).size == 1)
        assert(await(jobs.change(owner, false, job, false)) == 1)
        assert(await(jobs.finish(lease, true)) == 0)
        assert(await(jobs.list(owner, false, None, 0, 5)).head.state == "CANCELLED")
        val runner = app.injector.instanceOf[services.Runner]
        val lostId = await(jobs.enqueue(owner, "IMPORT", ref, "lost")).getOrElse(fail())
        val lost = await(jobs.claim()).getOrElse(fail())
        scala.util.Using.resource(pg.getPostgresDatabase.getConnection) { conn =>
          scala.util.Using.resource(
            conn.prepareStatement("update jobs set lease_until=now()-interval '1 minute' where id=?::uuid")
          ) { ps =>
            ps.setString(1, lostId)
            assert(ps.executeUpdate() == 1)
          }
        }
        val reclaimed = await(jobs.claim()).getOrElse(fail())
        assert(reclaimed.fence > lost.fence && reclaimed.id == lost.id)
        assert(await(jobs.heartbeat(lost)) == 0)
        assert(await(jobs.finish(lost, true)) == 0)
        assert(await(jobs.finish(reclaimed, false)) == 1)
        val input = UUID.randomUUID().toString
        val bytes = ("item,42\n" * 5000).getBytes("UTF-8")
        (0 until 20).foreach(n => await(jobs.chunk(input, n.toLong, bytes)))
        val imported = await(jobs.enqueue(owner, "IMPORT", input, "big")).getOrElse(fail())
        import scala.concurrent.duration._
        def runJob(id: String): Unit = {
          scala.concurrent.Await.result(runner.poll(), 90.seconds)
          val result = await(jobs.list(owner, false, Some(id), 0, 1)).head
          assert(result.state == "COMPLETED" && result.processed == 100000)
        }
        runJob(imported)
        runJob(await(jobs.enqueue(owner, "EXPORT", imported, "out")).getOrElse(fail()))
        assert(domain.Jobs.csv("k", "=1").startsWith("k,'="))
        val roles = app.injector.instanceOf[repositories.Roles]
        assert(await(roles.grants(u.id)) == Set("profile.read", "jobs.own", "uploads.own"))
        assert(!await(roles.change(u.id, u.id, "admin", true)))
        assert(!await(roles.change(u.id, UUID.randomUUID(), "operator", true)))
        val sessions = app.injector.instanceOf[repositories.Sessions]
        await(sessions.begin("state", "browser", "nonce", "verifier"))
        assert(await(sessions.take("state", "other")).isEmpty)
        assert(await(sessions.take("state", "browser")).nonEmpty)
        assert(await(sessions.take("state", "browser")).isEmpty)
        await(sessions.open("issuer", "subject", "key"))
        assert(await(sessions.lookup("key")).nonEmpty)
        await(sessions.end("key"))
        assert(await(sessions.lookup("key")).isEmpty)
        await(store.start(u.id, "original"))
        val a = store.consume("original", Some("a"))
        val b = store.consume("original", Some("b"))
        assert(List(await(a), await(b)).flatten == List(u.id))
        assert(await(store.consume("a", Some("c"))).isEmpty)
        assert(await(store.consume("b", Some("d"))).isEmpty)
        import play.api.libs.json.Json
        import play.api.test.FakeRequest
        val credentials =
          Json.obj("email" -> "b@example.org", "displayName" -> "B", "password" -> services.Opaque.fresh())
        def post(endpoint: String, data: play.api.libs.json.JsValue) =
          route(
            app,
            FakeRequest(POST, "/api/v1/auth/" + endpoint)
              .withHeaders("Host" -> "localhost")
              .withJsonBody(data)
          ).getOrElse(fail(endpoint))
        assert(status(post("register", credentials)) == OK)
        val login = post("login", credentials)
        assert(status(login) == OK)
        val body = contentAsJson(login)
        val bearer = "Bearer " + (body \ "accessToken").as[String]
        val target = await(dao.byEmail("b@example.org")).getOrElse(fail()).id
        def readOther() = route(
          app,
          FakeRequest(GET, s"/api/v1/jobs/$imported")
            .withHeaders("Host" -> "localhost", "Authorization" -> bearer)
        ).map(status(_))
        assert(readOther().contains(NOT_FOUND))
        scala.util.Using.resource(pg.getPostgresDatabase.getConnection) { conn =>
          scala.util.Using.resource(
            conn.prepareStatement("insert into user_roles values (?::uuid,'admin')")
          ) { ps =>
            ps.setString(1, owner)
            assert(ps.executeUpdate() == 1)
          }
        }
        assert(!await(roles.change(u.id, u.id, "admin", false)))
        assert(await(roles.change(u.id, target, "auditor", true)))
        assert(readOther().contains(OK))
        assert(!await(roles.change(target, u.id, "admin", false)))
        assert(await(roles.change(u.id, target, "auditor", false)))
        assert(readOther().contains(NOT_FOUND))
        assert(await(roles.change(u.id, target, "operator", true)))
        assert(await(roles.grants(target)).contains("jobs.manage.all"))
        assert(await(roles.change(u.id, target, "operator", false)))
        assert(
          route(
            app,
            FakeRequest(GET, "/api/v1/me").withHeaders("Host" -> "localhost", "Authorization" -> bearer)
          ).exists(status(_) == OK)
        )
        def sessionsRequest(method: String, path: String, auth: String) = route(
          app,
          FakeRequest(method, "/api/v1/sessions" + path)
            .withHeaders("Host" -> "localhost", "Authorization" -> auth)
        ).getOrElse(fail())
        val all = contentAsJson(sessionsRequest(GET, "", bearer)).as[Vector[play.api.libs.json.JsObject]]
        assert(all.size == 2)
        val other = all.find(x => !(x \ "current").as[Boolean]).getOrElse(fail())
        val otherPath = "/" + (other \ "id").as[String]
        val foreign = cache.bearer(app, u.id)
        assert(status(sessionsRequest(DELETE, otherPath, foreign)) == NOT_FOUND)
        assert(status(sessionsRequest(DELETE, otherPath, bearer)) == NO_CONTENT)
        assert(status(sessionsRequest(DELETE, otherPath, bearer)) == NOT_FOUND)
        val refresh = Json.obj("refreshToken" -> (body \ "refreshToken").as[String])
        val rotated = post("refresh", refresh)
        assert(status(rotated) == OK)
        assert(status(sessionsRequest(GET, "", bearer)) == UNAUTHORIZED)
        val renewed = "Bearer " + (contentAsJson(rotated) \ "accessToken").as[String]
        assert(status(sessionsRequest(GET, "", renewed)) == OK)
        val replacement = Json.obj("refreshToken" -> (contentAsJson(rotated) \ "refreshToken").as[String])
        assert(status(post("logout", replacement)) == NO_CONTENT)
        assert(status(post("refresh", replacement)) == UNAUTHORIZED)
        assert(status(sessionsRequest(GET, "", renewed)) == UNAUTHORIZED)
        val registry = app.injector.instanceOf[services.RedisSessionService]
        val devices = List.fill(3)(services.AccessIdentity(target, UUID.randomUUID(), UUID.randomUUID()))
        devices.foreach(d => assert(await(registry.open(d))))
        assert(!await(registry.active(devices.head)))
        assert(!await(registry.rotate(devices.head)))
        assert(await(registry.list(target)).toSet == devices.tail.map(_.sid).toSet)
      }
    } finally { cache.stop(); pg.close() }
  }
}
