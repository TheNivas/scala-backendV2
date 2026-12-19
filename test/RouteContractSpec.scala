import java.nio.file.{Files, Paths}
import org.scalatest.funsuite.AnyFunSuite
import play.api.libs.json.{JsObject, Json}
import scala.jdk.CollectionConverters._

class RouteContractSpec extends AnyFunSuite {
  private val mount = """->\s+(\S+)\s+(\w+)\.Routes""".r
  private val handler = """(GET|POST|PUT|DELETE)\s+(\S+)\s+.+""".r
  private def routes(file: String, prefix: String): Vector[(String, String)] =
    Files.readAllLines(Paths.get("conf", file)).asScala.toVector.flatMap {
      case mount(path, module) => routes(module + ".routes", prefix + path)
      case handler(verb, path) => Vector((verb.toLowerCase, (prefix + path).replaceAll(":(\\w+)", "{$1}")))
      case _                   => Vector.empty
    }
  test("each mounted Play operation has one documented contract") {
    val paths = (Json.parse(Files.readString(Paths.get("docs/api/openapi.yaml"))) \ "paths").as[JsObject]
    val documented = paths.fields.flatMap { case (path, methods) =>
      methods.as[JsObject].fields.map { case (method, op) =>
        List("summary", "description", "operationId").foreach(k => assert((op \ k).as[String].nonEmpty))
        assert((op \ "responses").as[JsObject].keys.exists(_.matches("[23][0-9]{2}")))
        (method, path)
      }
    }
    assert(documented.sorted == routes("routes", "").sorted)
  }
}
