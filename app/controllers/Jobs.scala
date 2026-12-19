package controllers

import akka.util.ByteString
import akka.stream.Materializer
import akka.stream.scaladsl.FileIO
import play.api.libs.streams.Accumulator
import javax.inject._
import ApiDtos._
import java.util.UUID
import play.api.mvc._
import play.api.libs.json.Json
import repositories.JobsDao
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class Jobs @Inject() (
    cc: ControllerComponents,
    access: AuthorizationAction,
    db: JobsDao,
    runner: services.Runner
)(implicit
    ec: ExecutionContext,
    mat: Materializer
) extends AbstractController(cc) {
  private implicit val writes: play.api.libs.json.OWrites[domain.Job] = Json.writes[domain.Job]
  def submit(source: Option[UUID]): EssentialAction = EssentialAction { r =>
    Accumulator.flatten(access.checkUserPermission(r, domain.Privilege.JobsOwn).map {
      case Left(error) => Accumulator.done(error)
      case Right(p) =>
        r.headers.get("Idempotency-Key").filter(_.matches("[A-Za-z0-9_-]{1,100}")) match {
          case None => Accumulator.done(BadRequest)
          case Some(key) =>
            val ref = source.getOrElse(UUID.randomUUID()).toString
            def enqueue(kind: String) = db.enqueue(p.id.toString, kind, ref, key).map {
              case Some(id) =>
                Accepted(Json.toJson(JobReceipt(id))).withHeaders("Location" -> s"/api/v1/jobs/$id")
              case None => NotFound
            }
            if (source.isDefined) Accumulator.done(enqueue("EXPORT"))
            else
              parse.maxLength(33554432, parse.temporaryFile).apply(r).mapFuture {
                case Left(result)   => Future.successful(result)
                case Right(Left(_)) => Future.successful(EntityTooLarge)
                case Right(Right(file)) =>
                  FileIO
                    .fromPath(file.path, 65536)
                    .zipWithIndex
                    .mapAsync(1) { case (chunk, n) =>
                      db.chunk(ref, n, chunk.toArray)
                    }
                    .runFold(0L)(_ + _)
                    .flatMap { size =>
                      if (size == 0) Future.successful(UnprocessableEntity) else enqueue("IMPORT")
                    }
              }
        }
    })
  }
  def list(offset: Int, limit: Int) = Action.async { r =>
    access.authorized(r, domain.Privilege.JobsOwn) { p =>
      db.list(p.id.toString, p.readsAll, None, offset, limit).map(jobs => Ok(Json.toJson(jobs)))
    }
  }
  private def show(id: UUID)(render: domain.Job => Result) = Action.async { r =>
    access.authorized(r, domain.Privilege.JobsOwn) { p =>
      db.list(p.id.toString, p.readsAll, Some(id.toString), 0, 1)
        .map(_.headOption.fold[Result](NotFound)(render))
    }
  }
  def detail(id: UUID) = show(id)(j => Ok(Json.toJson(j)))
  def progress(id: UUID) = show(id)(j => Ok(Json.toJson(Progress(j.processed, j.state))))
  def errors(id: UUID) = show(id)(j => Ok(Json.toJson(j.error.toList)))
  def download(id: UUID) = show(id) { j =>
    if (j.state != "COMPLETED" || j.kind != "EXPORT") Conflict
    else Ok.chunked(runner.rows(j.id).map { case (k, v) => ByteString(domain.Jobs.csv(k, v)) }).as("text/csv")
  }
  def cancel(id: UUID) = change(id, false)
  def retry(id: UUID) = change(id, true)
  private def change(id: UUID, retry: Boolean) = Action.async { r =>
    access.authorized(r, domain.Privilege.JobsOwn) { p =>
      db.change(p.id.toString, p.manages, id.toString, retry).map(n => if (n == 1) NoContent else NotFound)
    }
  }
}
