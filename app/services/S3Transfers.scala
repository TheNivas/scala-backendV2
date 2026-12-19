package services

import domain.{S3Mode, S3Object, Upload}
import repositories.UploadDao
import javax.inject._
import java.util.UUID
import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

case object UploadLimit extends RuntimeException("Reservation limit")
case object UploadConflict extends RuntimeException("Concurrent transfer")
case object UnknownUpload extends RuntimeException("Unknown transfer")

@Singleton
class S3Transfers @Inject() (db: UploadDao, store: S3Store)(implicit ec: ExecutionContext) {
  def reserve(owner: UUID, size: Long, sha: String, mode: S3Mode): Future[S3Object] = {
    val o = S3Object(
      Upload(UUID.randomUUID(), owner, size, sha, Instant.now().getEpochSecond + 7200),
      store.bucket,
      mode
    )
    db.reserveS3(o).flatMap {
      case false => Future.failed(UploadLimit)
      case true if mode == S3Mode.Multipart =>
        store
          .start(o)
          .flatMap { remote =>
            val active = o.copy(uploadId = Some(remote))
            db.attach(o.file.id, remote)
              .flatMap {
                case true  => Future.successful(active)
                case false => Future.failed(UploadConflict)
              }
              .recoverWith { case NonFatal(e) => store.abort(active).flatMap(_ => Future.failed(e)) }
          }
          .recoverWith { case NonFatal(e) => db.discardRemote(o).flatMap(_ => Future.failed(e)) }
      case true => Future.successful(o)
    }
  }
  def pending(id: UUID, owner: UUID) = db.pending(id, owner).map(_.getOrElse(throw UnknownUpload))
  def part(id: UUID, owner: UUID, n: Int) = pending(id, owner).map { o =>
    if (o.mode != S3Mode.Multipart || o.uploadId.isEmpty) throw UnknownUpload
    if (n < 1 || n > o.parts) throw InvalidObject
    o
  }
  def publish(o: S3Object)(send: => Future[String]): Future[Upload] = exclusive(o) {
    send.flatMap { tag => db.publishRemote(o, tag).map(ok => if (ok) o.file else throw UploadConflict) }
  }
  private def exclusive[A](o: S3Object)(work: => Future[A]): Future[A] = db.lockRemote(o).flatMap {
    case false => Future.failed(UploadConflict)
    case true =>
      work.recoverWith { case NonFatal(e) =>
        val reset =
          if (o.mode == S3Mode.Direct || e == InvalidObject) db.discardRemote(o) else db.unlockRemote(o)
        reset.flatMap(_ => Future.failed(e))
      }
  }
  def complete(id: UUID, owner: UUID) = db.location(id).flatMap {
    case Some(o) if o.file.owner == owner => db.owned(id, owner).map(_.getOrElse(throw UnknownUpload))
    case Some(_)                          => Future.failed(UnknownUpload)
    case None =>
      pending(id, owner).flatMap { o =>
        if (o.mode == S3Mode.Direct) Future.failed(UnknownUpload)
        else publish(o)(store.verify(o))
      }
  }
  def abort(id: UUID, owner: UUID) = pending(id, owner).flatMap { o =>
    if (o.mode != S3Mode.Multipart) Future.failed(UnknownUpload)
    else exclusive(o)(store.abort(o).flatMap(_ => db.discardRemote(o)))
  }
  def cleanup(): Future[Unit] = if (!store.enabled) Future.successful(())
  else
    db.expired(store.bucket).flatMap { ids =>
      ids.foldLeft(Future.successful(())) { (prev, key) =>
        prev.flatMap { _ =>
          val id = UUID.fromString(key)
          db.expiredObject(id)
            .flatMap {
              case Some(o) => store.remove(o).flatMap(_ => db.removed(id)).map(_ => ())
              case None    => Future.successful(())
            }
            .recover { case NonFatal(_) => Telemetry.counts.labels("s3_cleanup_failed").inc() }
        }
      }
    }
}
