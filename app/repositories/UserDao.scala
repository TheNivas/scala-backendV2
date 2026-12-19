package repositories

import domain._
import java.util.{Locale, UUID}
import java.time.Instant
import javax.inject._
import play.api.db.slick.DatabaseConfigProvider
import scala.concurrent.{ExecutionContext, Future}
import slick.jdbc.PostgresProfile
import slick.jdbc.PostgresProfile.api._
import scala.util.control.NonFatal

@Singleton
class UserDao @Inject() (provider: DatabaseConfigProvider, guard: services.Resilience)(implicit
    ec: ExecutionContext
) extends Users
    with Readiness {
  private val db = provider.get[PostgresProfile].db
  private class Rows(tag: Tag) extends Table[User](tag, "users") {
    def id = column[UUID]("id", O.PrimaryKey)
    def email = column[String]("email")
    def name = column[String]("display_name")
    def hash = column[Option[String]]("password_hash")
    def created = column[Instant]("created_at")
    def updated = column[Instant]("updated_at")
    def * = (id, email, name, hash, created, updated).mapTo[User]
  }
  private val rows = TableQuery[Rows]
  private def normalize(s: String) = s.trim.toLowerCase(Locale.ROOT)
  def create(user: User): Future[Either[UserError, User]] = {
    val u = user.copy(email = normalize(user.email))
    val insert = (rows += u).andThen(
      sqlu"insert into account_events(user_id,event) values (${u.id.toString}::uuid, 'created')"
    )
    db.run(insert.transactionally).map(_ => Right(u)).recover {
      case e: org.postgresql.util.PSQLException
          if e.getSQLState == "23505" &&
            Option(e.getServerErrorMessage).exists(_.getConstraint == "users_email") =>
        Left(DuplicateEmail)
    }
  }
  def byEmail(email: String) = db.run(rows.filter(_.email === normalize(email)).result.headOption)
  def byId(id: UUID) = db.run(rows.filter(_.id === id).result.headOption)
  def page(offset: Int, limit: Int): Future[Seq[User]] =
    db.run(rows.sortBy(_.id).drop(offset.max(0)).take(limit.max(0).min(100)).result)
  def available() =
    guard.database(db.run(sql"select 1".as[Int].head)).map(_ == 1).recover { case NonFatal(_) => false }
}
