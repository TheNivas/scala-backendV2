package domain

import java.util.UUID
import scala.concurrent.Future

case class Upload(id: UUID, owner: UUID, size: Long, sha256: String, expires: Long)
trait UploadRepository {
  def findByStorageKey(key: UUID, owner: UUID): Future[Option[Upload]]
}
trait Uploads extends UploadRepository {
  final def findByStorageKey(key: UUID, owner: UUID) = owned(key, owner)
  def reserve(file: Upload): Future[Boolean]
  def claim(id: UUID, expires: Long): Future[Option[Upload]]
  def publish(id: UUID): Future[Boolean]
  def fail(id: UUID): Future[Unit]
  def owned(id: UUID, owner: UUID): Future[Option[Upload]]
  def submit(id: UUID, owner: UUID): Future[Option[String]]
}
