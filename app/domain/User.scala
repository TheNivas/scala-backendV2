package domain

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

final case class User(
    id: UUID,
    email: String,
    displayName: String,
    passwordHash: Option[String],
    createdAt: Instant,
    updatedAt: Instant
) {
  override def toString = s"User($id)"
}
sealed trait UserError
case object DuplicateEmail extends UserError
trait Users {
  def create(user: User): Future[Either[UserError, User]]
  def byEmail(email: String): Future[Option[User]]
  def byId(id: UUID): Future[Option[User]]
  def page(offset: Int, limit: Int): Future[Seq[User]]
}
trait Readiness { def available(): Future[Boolean] }
