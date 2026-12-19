package controllers

import javax.inject._
import ApiDtos._
import java.util.UUID
import java.util.concurrent.Semaphore
import scala.concurrent.{Future, ExecutionContext}
import scala.util.control.NonFatal
import play.api.mvc._
import play.api.libs.json.Json
import play.api.libs.streams.Accumulator
import akka.util.ByteString
import akka.stream.Materializer
import domain.{Upload, S3Mode}
import services.{
  S3Store,
  S3Transfers,
  SignedPut,
  UnknownUpload,
  UploadConflict,
  InvalidObject,
  UploadLimit,
  MissingParts
}
import software.amazon.awssdk.services.s3.model.S3Exception

@Singleton
class S3Uploads @Inject() (
    cc: ControllerComponents,
    access: AuthorizationAction,
    store: S3Store,
    service: S3Transfers,
    c: play.api.Configuration
)(implicit mat: Materializer, ec: ExecutionContext)
    extends AbstractController(cc) {
  private val max = c.get[Long]("uploads.maxBytes")
  private val proxyLimit = math.min(max, 32L * 1024 * 1024)
  private val fileIO = mat.system.dispatchers.lookup("akka.actor.default-blocking-io-dispatcher")
  private val permits = new Semaphore(4)
  private def respond: PartialFunction[Throwable, Result] = {
    case UnknownUpload                 => NotFound
    case UploadConflict | MissingParts => Conflict
    case InvalidObject                 => UnprocessableEntity
    case UploadLimit                   => TooManyRequests.withHeaders("Retry-After" -> "60")
    case e: S3Exception if Set(404, 409, 412)(e.statusCode()) => Conflict
    case NonFatal(_)                                          => ServiceUnavailable
  }
  private def api(r: RequestHeader)(f: UUID => Future[Result]) =
    access.authorized(r, domain.Privilege.UploadsOwn) { p =>
      if (!store.enabled) Future.successful(ServiceUnavailable)
      else f(p.id).recover(respond)
    }
  private def receipt(f: Upload) = Created(Json.toJson(UploadReceipt(f.id, f.size, f.sha256)))
    .withHeaders("Location" -> s"/api/v1/uploads/${f.id}")
  private def grant(id: UUID, s: SignedPut) = Created(
    Json.toJson(S3Grant(id, s.url, "PUT", s.headers, s.expires))
  ).withHeaders("Cache-Control" -> "no-store")
  private def begin(mode: S3Mode) = Action.async(parse.json(2048)) { r =>
    api(r) { owner =>
      r.body
        .validate[UploadRequest]
        .fold(
          _ => Future.successful(UnprocessableEntity),
          {
            case UploadRequest(n, _)
                if n > max || n > (if (mode == S3Mode.Multipart) 10000L * 8388608
                                   else 5L * 1024 * 1024 * 1024) =>
              Future.successful(EntityTooLarge)
            case UploadRequest(n, sum) if n > 0 && sum.matches("[0-9a-f]{64}") =>
              service.reserve(owner, n, sum, mode).flatMap { o =>
                if (mode == S3Mode.Multipart)
                  Future.successful(
                    Created(
                      Json.toJson(S3Session(o.file.id, o.partSize, o.parts, o.file.expires))
                    )
                  )
                else store.sign(o, None).map(grant(o.file.id, _))
              }
            case _ => Future.successful(UnprocessableEntity)
          }
        )
    }
  }
  def presign = begin(S3Mode.Presigned)
  def multipart = begin(S3Mode.Multipart)
  def signPart(id: UUID, number: Int) = Action.async(parse.empty) { r =>
    api(r) { owner =>
      service.part(id, owner, number).flatMap(o => store.sign(o, Some(number))).map(grant(id, _))
    }
  }
  def complete(id: UUID) = Action.async(parse.empty) { r =>
    api(r)(owner => service.complete(id, owner).map(receipt))
  }
  def abort(id: UUID) = Action.async(parse.empty) { r =>
    api(r)(owner => service.abort(id, owner).map(_ => NoContent))
  }
  def direct = proxy(None)
  def part(id: UUID, number: Int) = proxy(Some(id -> number))
  private type Intake = Accumulator[ByteString, Result]
  private def done(r: Result): Intake = Accumulator.done(r)
  private def proxy(part: Option[(UUID, Int)]): EssentialAction = EssentialAction { r =>
    val size = r.headers.get("Content-Length").flatMap(_.toLongOption).getOrElse(0L)
    val checksum = r.headers.get("X-Checksum-SHA256").filter(_.matches("[0-9a-f]{64}"))
    def prepare(p: Principal): Future[Intake] = {
      val selected = part match {
        case Some((id, n)) => service.part(id, p.id, n).map(Some(_))
        case None          => Future.successful(None)
      }
      selected.map { target =>
        if (target.exists(o => part.exists(t => o.length(t._2) != size))) done(UnprocessableEntity)
        else if (!permits.tryAcquire()) done(TooManyRequests.withHeaders("Retry-After" -> "5"))
        else
          parse
            .maxLength(size, parse.temporaryFile)
            .apply(r)
            .mapFuture {
              case Left(error)    => Future.successful(error)
              case Right(Left(_)) => Future.successful(EntityTooLarge)
              case Right(Right(file)) =>
                val result = (target, part, checksum) match {
                  case (Some(o), Some((_, n)), _) =>
                    store.part(o, n, file.path).map(tag => Ok(Json.toJson(PartReceipt(n, tag))))
                  case (None, None, Some(hash)) =>
                    service
                      .reserve(p.id, size, hash, S3Mode.Direct)
                      .flatMap(o => service.publish(o)(store.put(o, file.path)))
                      .map(receipt)
                  case _ => Future.successful(BadRequest)
                }
                result.andThen { case _ =>
                  java.nio.file.Files.deleteIfExists(file.path)
                  ()
                }(fileIO)
            }
            .recover(respond)
            .map { result => permits.release(); result }
      }
    }
    Accumulator.flatten(
      access
        .checkUserPermission(r, domain.Privilege.UploadsOwn)
        .flatMap {
          case Left(error)         => Future.successful(done(error))
          case _ if !store.enabled => Future.successful(done(ServiceUnavailable))
          case _
              if !r.contentType.contains("application/octet-stream") || r.headers
                .hasHeader("Content-Encoding") =>
            Future.successful(done(UnsupportedMediaType))
          case _ if size <= 0 || (part.isEmpty && checksum.isEmpty) => Future.successful(done(BadRequest))
          case _ if size > proxyLimit                               => Future.successful(done(EntityTooLarge))
          case Right(p)                                             => prepare(p)
        }
        .recover(respond.andThen(done _))
    )
  }
}
