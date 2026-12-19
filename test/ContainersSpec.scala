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
    val kc = new GenericContainer[Nothing]("quay.io/keycloak/keycloak:26.1")
    redis.addExposedPort(6379)
    kc.addExposedPort(8080)
    kc.setCommand("start-dev")
    kc.setWaitStrategy(
      Wait
        .forHttp("/realms/master/.well-known/openid-configuration")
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
          "oidc.issuer" -> s"http://${kc.getHost}:${kc.getMappedPort(8080)}/realms/master"
        )
        .build()
      running(app) {
        assert(await(app.injector.instanceOf[domain.Readiness].available()))
        val request = play.api.test.FakeRequest(GET, "/auth/oidc/login").withHeaders("Host" -> "localhost")
        assert(route(app, request).exists(status(_) == SEE_OTHER))
      }
    } finally { kc.stop(); redis.stop(); pg.stop() }
  }
}
