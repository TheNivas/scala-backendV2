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
      }
    } finally pg.close()
  }
}
