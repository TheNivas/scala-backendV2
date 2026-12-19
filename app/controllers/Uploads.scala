package controllers

import java.time.Instant
import java.util.UUID
import java.util.concurrent.Semaphore
import javax.inject._
import ApiDtos._
import akka.stream.Materializer
import akka.util.ByteString
import play.api.libs.json.Json
import play.api.libs.streams.Accumulator
import play.api.mvc._
import scala.concurrent.{ExecutionContext, Future}
import services.{UploadSigner, UploadStorage}

@Singleton
class Uploads @Inject() (
    cc: ControllerComponents,
    access: AuthorizationAction,
    repo: domain.Uploads,
    storage: UploadStorage,
    signer: UploadSigner,
    config: play.api.Configuration
)(implicit ec: ExecutionContext, mat: Materializer)
    extends AbstractController(cc) {
  private val max = config.get[Long]("uploads.maxBytes")
  private val slots = new Semaphore(config.get[Int]("uploads.concurrent"))
  def presign = Action.async(parse.json(2048)) { r =>
    access.authorized(r, domain.Privilege.UploadsOwn) { p =>
      r.body
        .validate[UploadRequest]
        .fold(
          _ => Future.successful(UnprocessableEntity),
          {
            case UploadRequest(n, _) if n > max => Future.successful(EntityTooLarge)
            case UploadRequest(n, sum) if n > 0 && sum.matches("[a-f0-9]{64}") =>
              val file = domain.Upload(UUID.randomUUID(), p.id, n, sum, Instant.now().getEpochSecond + 900)
              val url = signer.url(file)
              repo.reserve(file).map {
                case true =>
                  Created(
                    Json.toJson(UploadGrant(file.id, "PUT", url, file.expires, "application/octet-stream", n))
                  )
                    .withHeaders("Cache-Control" -> "no-store")
                case false => TooManyRequests.withHeaders("Retry-After" -> "60")
              }
            case _ => Future.successful(UnprocessableEntity)
          }
        )
    }
  }
  private type Intake = Accumulator[ByteString, Result]
  private def receive(file: domain.Upload, length: Option[Long]): Intake = {
    def abort(result: Result): Future[Result] = repo.fail(file.id).map(_ => result)
    if (length.exists(_ != file.size)) Accumulator.done(abort(UnprocessableEntity))
    else
      Accumulator(storage.sink(file))
        .mapFuture { valid =>
          if (!valid) abort(UnprocessableEntity)
          else
            repo.publish(file.id).map {
              case false => Conflict
              case true =>
                Created(Json.toJson(UploadReceipt(file.id, file.size, file.sha256)))
                  .withHeaders("Location" -> s"/api/v1/uploads/${file.id}")
            }
        }
        .recoverWith {
          case _: akka.stream.StreamLimitReachedException => abort(EntityTooLarge)
          case _: java.util.concurrent.TimeoutException   => abort(RequestTimeout)
          case scala.util.control.NonFatal(_)             => abort(ServiceUnavailable)
        }
  }
  def put(id: UUID): EssentialAction = EssentialAction { r =>
    val expiry = for {
      Seq(exp) <- r.queryString.get("expires")
      expires <- exp.toLongOption
      Seq(sig) <- r.queryString.get("signature")
      if signer.valid(id, expires, sig)
    } yield expires
    expiry match {
      case None => Accumulator.done(Forbidden)
      case Some(_)
          if !r.contentType.contains("application/octet-stream") || r.headers.hasHeader("Content-Encoding") =>
        Accumulator.done(UnsupportedMediaType)
      case Some(_) if !slots.tryAcquire() =>
        Accumulator.done(TooManyRequests.withHeaders("Retry-After" -> "5"))
      case Some(exp) =>
        val intake: Future[Intake] = repo.claim(id, exp).map {
          case Some(file) => receive(file, r.headers.get("Content-Length").flatMap(_.toLongOption))
          case None       => Accumulator.done(Conflict)
        }
        Accumulator
          .flatten(intake)
          .through(
            akka.stream.scaladsl
              .Flow[ByteString]
              .watchTermination() { (_, done) => done.onComplete(_ => slots.release()); akka.NotUsed }
          )
    }
  }
  def download(id: UUID) = Action.async { r =>
    access.authorized(r, domain.Privilege.UploadsOwn) { p =>
      repo.owned(id, p.id).map {
        case None => NotFound
        case Some(file) =>
          Ok.sendEntity(
            play.api.http.HttpEntity
              .Streamed(storage.read(id.toString), Some(file.size), Some("application/octet-stream"))
          ).withHeaders(
            "Content-Disposition" -> s"attachment; filename=$id.bin",
            "Cache-Control" -> "no-store",
            "X-Content-Type-Options" -> "nosniff",
            "X-Checksum-SHA256" -> file.sha256
          )
      }
    }
  }
  def submit(id: UUID) = Action.async(parse.empty) { r =>
    access.authorized(r, domain.Privilege.UploadsOwn) { p =>
      if (!p.permissions(domain.Privilege.JobsOwn)) Future.successful(Forbidden)
      else
        repo
          .findByStorageKey(id, p.id)
          .flatMap {
            case Some(file) if file.owner == p.id => repo.submit(file.id, p.id);
            case _                                => Future.successful(None)
          }
          .map {
            case None => NotFound
            case Some(job) =>
              Accepted(Json.toJson(JobReceipt(job))).withHeaders("Location" -> s"/api/v1/jobs/$job")
          }
    }
  }
}
