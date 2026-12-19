import org.scalatest.funsuite.AnyFunSuite
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.libs.json.Json
import play.api.test.{Helpers, TestServer}
import play.api.test.Helpers._
import java.net.URI
import java.net.http.{HttpRequest, HttpClient, HttpResponse}
import java.net.http.HttpRequest.BodyPublishers
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.time.{Duration, Instant}
import scala.util.Using

class UploadSpec extends AnyFunSuite {
  test("signed PUT streams beyond 32 MiB, verifies integrity and publishes once to its owner") {
    val cache = new TestRedis
    val pg = EmbeddedPostgres.builder().start()
    val file = Files.createTempFile("platform-test", ".bin")
    try {
      val app = new GuiceApplicationBuilder()
        .configure(
          "limits.uri" -> cache.uri,
          "play.filters.disabled" -> Seq("controllers.Throttle"),
          "jobs.enabled" -> false,
          "uploads.signingKey" -> services.Opaque.fresh(),
          "jwt.key" -> java.util.Base64.getEncoder.encodeToString(services.Opaque.fresh().getBytes("UTF-8")),
          "slick.dbs.default.db.url" -> pg.getJdbcUrl("postgres", "postgres"),
          "play.evolutions.enabled" -> true
        )
        .build()
      val server = TestServer(0, app)
      Helpers.running(server) {
        val base = "http://localhost:" + server.runningHttpPort.getOrElse(fail())
        val http = HttpClient.newHttpClient()
        val tokens = app.injector.instanceOf[services.Tokens]
        def account() = {
          val id = UUID.randomUUID()
          val now = Instant.now()
          assert(
            Helpers
              .await(
                app.injector
                  .instanceOf[domain.Users]
                  .create(domain.User(id, s"$id@example.org", "test", None, now, now))
              )
              .isRight
          )
          cache.bearer(app, id)
        }
        val owner = account()
        val other = account()
        def request(path: String) =
          HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofMinutes(2))
        def send(b: HttpRequest.Builder) = http.send(b.build(), HttpResponse.BodyHandlers.ofString())
        def grant(n: Long, sum: String) = send(
          request("/api/v1/uploads/presign")
            .header("Authorization", owner)
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(Json.obj("size" -> n, "sha256" -> sum).toString))
        )
        def sign(n: Long, sum: String) = {
          val res = grant(n, sum)
          assert(res.statusCode() == 201, res.body())
          val uri = URI.create((Json.parse(res.body()) \ "url").as[String])
          uri.getPath + "?" + uri.getRawQuery
        }
        def put(path: String, bytes: HttpRequest.BodyPublisher) =
          send(request(path).header("Content-Type", "application/octet-stream").PUT(bytes)).statusCode()
        val digest = MessageDigest.getInstance("SHA-256")
        val block = Array.fill[Byte](1024 * 1024)(42)
        Using.resource(Files.newOutputStream(file)) { out =>
          (1 to 33).foreach { _ => out.write(block); digest.update(block) }
        }
        val sum = java.util.HexFormat.of().formatHex(digest.digest())
        assert(grant(0, sum).statusCode() == 422)
        assert(grant(1073741825L, sum).statusCode() == 413)
        val signed = sign(Files.size(file), sum)
        val path = signed.takeWhile(_ != '?')
        assert(send(request(path).header("Authorization", owner)).statusCode() == 404)
        assert(put(signed + "x", BodyPublishers.ofString("x")) == 403)
        assert(put(signed.replaceFirst("expires=[0-9]+", "expires=1"), BodyPublishers.ofString("x")) == 403)
        assert(put(signed, BodyPublishers.ofFile(file)) == 201)
        assert(put(signed, BodyPublishers.ofString("x")) == 409)
        assert(send(request(path).header("Authorization", other)).statusCode() == 404)
        val download = http.send(
          request(path).header("Authorization", owner).build(),
          HttpResponse.BodyHandlers.ofInputStream()
        )
        assert(download.statusCode() == 200)
        Using.resource(new java.security.DigestInputStream(download.body(), digest)) { in =>
          assert(in.transferTo(java.io.OutputStream.nullOutputStream()) == Files.size(file))
        }
        assert(java.util.HexFormat.of().formatHex(digest.digest()) == sum)
        val bad = sign(3, sum)
        assert(put(bad, BodyPublishers.ofString("bad")) == 422)
        assert(send(request(bad.takeWhile(_ != '?')).header("Authorization", owner)).statusCode() == 404)
        val csv = "row,42\n".getBytes("UTF-8")
        val good = sign(csv.length, java.util.HexFormat.of().formatHex(digest.digest(csv)))
        assert(put(good, BodyPublishers.ofByteArray(csv)) == 201)
        def submit(auth: String) = send(
          request(good.takeWhile(_ != '?') + "/import")
            .header("Authorization", auth)
            .POST(BodyPublishers.noBody())
        )
        assert(submit(other).statusCode() == 404)
        val race = sign(csv.length, java.util.HexFormat.of().formatHex(digest.digest(csv)))
        def compete() = http.sendAsync(
          request(race)
            .header("Content-Type", "application/octet-stream")
            .PUT(BodyPublishers.ofByteArray(csv))
            .build(),
          HttpResponse.BodyHandlers.discarding()
        )
        val attempts = List(compete(), compete())
        assert(attempts.map(_.join().statusCode()).sorted == List(201, 409))
        val wrongLength = sign(8, sum)
        assert(put(wrongLength, BodyPublishers.ofString("short")) == 422)
        val job = submit(owner)
        assert(job.statusCode() == 202)
        assert(job.body() == submit(owner).body())
        Helpers.await(app.injector.instanceOf[services.Runner].poll())
        val result = send(
          request("/api/v1/jobs/" + (Json.parse(job.body()) \ "id").as[String]).header("Authorization", owner)
        )
        // Existing reservations consume part of the 4 GiB budget.
        (1 to 3).foreach(_ => assert(grant(1073741824L, sum).statusCode() == 201))
        assert(grant(1073741824L, sum).statusCode() == 429)
        assert(grant(1L, sum).statusCode() == 201)
        assert(grant(1L, sum).statusCode() == 429)
        assert((Json.parse(result.body()) \ "state").as[String] == "COMPLETED")
      }
    } finally { cache.stop(); Files.deleteIfExists(file); pg.close() }
  }
}
