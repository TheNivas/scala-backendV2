package controllers

import akka.stream.Materializer
import akka.stream.scaladsl.FileIO
import akka.util.ByteString
import javax.inject._
import java.util.UUID
import play.api.mvc._
import play.api.libs.json.Json
import repositories.JobsDao
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class Jobs @Inject() (cc: ControllerComponents, access: Access, db: JobsDao, runner: services.Runner)(implicit
    ec: ExecutionContext,
    mat: Materializer
) extends AbstractController(cc) {
  private implicit val writes: play.api.libs.json.OWrites[domain.Job] = Json.writes[domain.Job]
  def submit(source: Option[UUID]) = Action.async(parse.maxLength(33554432, parse.temporaryFile)) { r =>
    access(r, "jobs.own") { p =>
      if (r.body.isLeft) Future.successful(EntityTooLarge)
      else
        r.headers.get("Idempotency-Key").filter(_.matches("[A-Za-z0-9_-]{1,100}")) match {
          case None => Future.successful(BadRequest)
          case Some(key) =>
            val ref = source.getOrElse(UUID.randomUUID()).toString
            val stored =
              if (source.isDefined) Future.successful(1L)
              else
                FileIO
                  .fromPath(r.body.toOption.fold(throw new IllegalStateException())(_.path), 65536)
                  .zipWithIndex
                  .mapAsync(1) { case (chunk, n) =>
                    db.chunk(ref, n, chunk.toArray)
                  }
                  .runFold(0L)(_ + _)
            stored.flatMap { size =>
              if (size == 0) Future.successful(UnprocessableEntity)
              else
                db.enqueue(p.id.toString, if (source.isDefined) "EXPORT" else "IMPORT", ref, key).map {
                  case Some(id) =>
                    Accepted(Json.obj("id" -> id)).withHeaders("Location" -> s"/api/v1/jobs/$id")
                  case None => NotFound
                }
            }
        }
    }
  }
  def list(offset: Int, limit: Int) = Action.async { r =>
    access(r, "jobs.own") { p =>
      db.list(p.id.toString, p.readsAll, None, offset, limit).map(jobs => Ok(Json.toJson(jobs)))
    }
  }
  def show(id: UUID, view: String) = Action.async { r =>
    access(r, "jobs.own") { p =>
      db.list(p.id.toString, p.readsAll, Some(id.toString), 0, 1)
        .map(_.headOption match {
          case None => NotFound
          case Some(j) =>
            view match {
              case "progress" => Ok(Json.obj("processed" -> j.processed, "state" -> j.state))
              case "errors"   => Ok(Json.toJson(j.error.toList))
              case "download" if j.state == "COMPLETED" && j.kind == "EXPORT" =>
                Ok.chunked(runner.rows(j.id).map { case (k, v) => ByteString(domain.Jobs.csv(k, v)) })
                  .as("text/csv")
              case "download" => Conflict
              case "detail"   => Ok(Json.toJson(j))
              case _          => NotFound
            }
        })
    }
  }
  def change(id: UUID, op: String) = Action.async { r =>
    access(r, "jobs.own") { p =>
      if (!Set("cancel", "retry")(op)) Future.successful(NotFound)
      else
        db.change(p.id.toString, p.manages, id.toString, op == "retry")
          .map(n => if (n == 1) NoContent else NotFound)
    }
  }
}
