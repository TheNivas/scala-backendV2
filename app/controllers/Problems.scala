package controllers

import akka.stream.Materializer
import javax.inject._
import play.api.mvc._
import play.api.libs.json.Json
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal
import java.util.UUID

@Singleton
class Problems @Inject() (implicit val mat: Materializer, ec: ExecutionContext) extends Filter {
  def apply(next: RequestHeader => Future[Result])(r: RequestHeader): Future[Result] = {
    val id = UUID.randomUUID().toString
    next(r).recover { case NonFatal(_) => Results.InternalServerError }.map { response =>
      val status = response.header.status
      val result =
        if (status < 400) response
        else {
          val title = akka.http.scaladsl.model.StatusCodes.getForKey(status).fold("Request failed")(_.reason)
          val body = Json.obj(
            "type" -> "about:blank",
            "status" -> status,
            "title" -> title,
            "requestId" -> id,
            "errors" -> Json.arr()
          )
          Results
            .Status(status)(body)
            .as("application/problem+json")
            .withHeaders(
              response.header.headers
                .filter(k => Set("retry-after", "www-authenticate")(k._1.toLowerCase))
                .toSeq: _*
            )
        }
      result.withHeaders(
        "X-Request-ID" -> id,
        "Content-Security-Policy" -> "default-src 'none'; frame-ancestors 'none'",
        "Referrer-Policy" -> "no-referrer"
      )
    }
  }
}
