import org.scalatest.funsuite.AnyFunSuite
import org.testcontainers.containers.{GenericContainer, PostgreSQLContainer}
import org.testcontainers.containers.wait.strategy.Wait
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.test.{Helpers, TestServer}
import play.api.test.Helpers._
import play.api.libs.json.{Json, JsValue}
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.net.http.HttpRequest.BodyPublishers
import java.time.{Duration, Instant}
import java.util.{UUID, HexFormat}
import java.security.MessageDigest

class S3Spec extends AnyFunSuite {
  test("authenticated direct, signed and mixed multipart S3 transfers, integrity and ownership") {
    assume(sys.env.get("CONTAINERS").contains("true"), "requires local Docker")
    val cache = new TestRedis
    val pg = new PostgreSQLContainer[Nothing]("postgres:16")
    val moto = new GenericContainer[Nothing]("motoserver/moto:5.1.11")
    moto.addExposedPort(5000)
    moto.setWaitStrategy(Wait.forHttp("/").forPort(5000))
    val props =
      Map("aws.accessKeyId" -> services.Opaque.fresh(), "aws.secretAccessKey" -> services.Opaque.fresh())
    val prior = props.keys.map(k => k -> sys.props.get(k)).toMap
    try {
      pg.start()
      moto.start()
      props.foreach { case (k, v) => sys.props.update(k, v) }
      val http = HttpClient.newHttpClient()
      val endpoint = s"http://${moto.getHost}:${moto.getMappedPort(5000)}"
      val bucket = "platform-files"
      def builder(url: String) = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(45))
      assert(
        http
          .send(
            builder(s"$endpoint/$bucket").PUT(BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.discarding()
          )
          .statusCode() == 200
      )
      val app = new GuiceApplicationBuilder()
        .configure(
          "limits.uri" -> cache.uri,
          "play.filters.disabled" -> Seq("controllers.Throttle"),
          "jobs.enabled" -> false,
          "jwt.key" -> java.util.Base64.getEncoder.encodeToString(services.Opaque.fresh().getBytes("UTF-8")),
          "slick.dbs.default.db.url" -> pg.getJdbcUrl,
          "slick.dbs.default.db.user" -> pg.getUsername,
          "slick.dbs.default.db.password" -> pg.getPassword,
          "play.evolutions.enabled" -> true,
          "s3.enabled" -> true,
          "s3.region" -> "us-east-1",
          "s3.bucket" -> bucket,
          "s3.endpoint" -> endpoint,
          "s3.pathStyle" -> true
        )
        .build()
      val server = TestServer(0, app)
      running(server) {
        val origin = "http://localhost:" + server.runningHttpPort.getOrElse(fail()) + "/api/v1/"
        def user() = {
          val id = UUID.randomUUID()
          val now = Instant.now()
          assert(
            await(
              app.injector
                .instanceOf[domain.Users]
                .create(domain.User(id, s"$id@example.org", "user", None, now, now))
            ).isRight
          )
          cache.bearer(app, id)
        }
        val owner = user()
        val other = user()
        def sha(data: Array[Byte]) =
          HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data))
        def request(path: String, auth: String = owner) = builder(origin + path).header("Authorization", auth)
        def send(b: HttpRequest.Builder, code: Int) = {
          val response = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray())
          assert(response.statusCode() == code, s"Expected $code, got ${response.statusCode()}")
          if (response.body().isEmpty) Json.obj() else Json.parse(response.body())
        }
        def post(path: String, status: Int, auth: String = owner) =
          send(request("s3/" + path, auth).POST(BodyPublishers.noBody()), status)
        def begin(mode: String, data: Array[Byte]) = send(
          request("s3/" + mode)
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(Json.obj("size" -> data.length, "sha256" -> sha(data)).toString())),
          201
        )
        def signed(grant: JsValue, data: Array[Byte]) = {
          val url = (grant \ "url").as[String]
          require(url.startsWith(endpoint + "/"))
          val b = builder(url)
          val headers = (grant \ "headers").as[Map[String, String]]
          assert(headers.exists { case (k, v) =>
            k.equalsIgnoreCase("content-length") && v == data.length.toString
          })
          headers.foreach { case (k, v) => if (!k.equalsIgnoreCase("content-length")) b.header(k, v) }
          val status = http
            .send(b.PUT(BodyPublishers.ofByteArray(data)).build(), HttpResponse.BodyHandlers.discarding())
            .statusCode()
          assert(status == 200)
        }
        def proxy(path: String, data: Array[Byte], status: Int, hash: String) = send(
          request("s3/" + path)
            .header("Content-Type", "application/octet-stream")
            .header("X-Checksum-SHA256", hash)
            .PUT(BodyPublishers.ofByteArray(data)),
          status
        )
        def id(json: JsValue) = (json \ "id").as[String]
        def read(key: String, expected: Array[Byte]) = {
          val result = http.send(request("uploads/" + key).build(), HttpResponse.BodyHandlers.ofByteArray())
          assert(result.statusCode() == 200)
          assert(sha(result.body()) == sha(expected))
          send(request("uploads/" + key, other), 404)
        }
        val data = "name,value\n".getBytes("UTF-8")
        proxy("direct", data, 422, sha(Array.emptyByteArray))
        val direct = id(proxy("direct", data, 201, sha(data)))
        read(direct, data)
        val job = id(send(request(s"uploads/$direct/import").POST(BodyPublishers.noBody()), 202))
        await(app.injector.instanceOf[services.Runner].poll())
        assert((send(request("jobs/" + job), 200) \ "state").as[String] == "COMPLETED")
        val grant = begin("presign", data)
        val single = id(grant)
        send(request("uploads/" + single), 404)
        signed(grant, data)
        post(single + "/complete", 404, other)
        post(single + "/complete", 201)
        post(single + "/complete", 201)
        read(single, data)
        val first = Array.fill[Byte](8388608)(65)
        val combined = first ++ data
        val session = id(begin("multipart", combined))
        post(session + "/parts/1/presign", 404, other)
        post(session + "/parts/3/presign", 422)
        post(session + "/complete", 409)
        signed(post(session + "/parts/1/presign", 201), first)
        proxy(session + "/parts/2", data, 200, sha(data))
        post(session + "/complete", 201)
        read(session, combined)
        val bad = id(begin("multipart", data))
        proxy(bad + "/parts/1", data.reverse, 200, sha(data.reverse))
        post(bad + "/complete", 422)
        send(request("uploads/" + bad), 404)
        val cancelled = id(begin("multipart", data))
        send(request("s3/" + cancelled, other).DELETE(), 404)
        send(request("s3/" + cancelled).DELETE(), 204)
        post(cancelled + "/complete", 404)
      }
    } finally {
      cache.stop()
      prior.foreach { case (k, v) =>
        v match { case Some(value) => sys.props.update(k, value); case None => sys.props.remove(k) }
      }
      moto.stop()
      pg.stop()
    }
  }
}
