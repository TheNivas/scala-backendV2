package repositories

import javax.inject._
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import play.api.db.slick.DatabaseConfigProvider
import slick.jdbc.PostgresProfile
import slick.jdbc.PostgresProfile.api._

trait Refresh {
  def start(owner: UUID, digest: String, family: UUID = UUID.randomUUID()): Future[Unit]
  def family(digest: String): Future[Option[(UUID, UUID)]]
  def revoke(owner: UUID, sid: UUID): Future[Int]
  def consume(digest: String, next: Option[String]): Future[Option[UUID]]
}
@Singleton
class RefreshDao @Inject() (p: DatabaseConfigProvider)(implicit ec: ExecutionContext) extends Refresh {
  private val db = p.get[PostgresProfile].db
  def family(digest: String) = db
    .run(
      sql"""select f.owner_id::text,f.id::text from refresh_tokens t join families f on f.id=t.family where t.digest=$digest"""
        .as[(String, String)]
        .headOption
    )
    .map(_.map { case (a, b) => UUID.fromString(a) -> UUID.fromString(b) })
  def revoke(owner: UUID, sid: UUID) = db.run(
    sqlu"""update families set revoked=true where owner_id=${owner.toString}::uuid and id=${sid.toString}::uuid"""
  )
  def start(owner: UUID, digest: String, family: UUID) = {
    val f = family.toString
    db.run(
      (sqlu"insert into families(id,owner_id) values ($f::uuid,${owner.toString}::uuid)" andThen
        sqlu"insert into refresh_tokens(digest,family) values ($digest,$f::uuid)").transactionally
    ).map(_ => ())
  }
  def consume(digest: String, next: Option[String]): Future[Option[UUID]] = {
    val lock = sql"""select f.id::text,f.owner_id::text,t.consumed from refresh_tokens t
      join families f on f.id=t.family where t.digest=$digest and not f.revoked
      and f.expires>now() for update of f,t""".as[(String, String, Boolean)].headOption
    // Rejection is a successful transaction so reuse commits revocation.
    val action: DBIO[Option[UUID]] = lock.flatMap {
      case None => DBIO.successful(None)
      case Some((f, owner, used)) =>
        next match {
          case Some(n) if !used =>
            sqlu"update refresh_tokens set consumed=true where digest=$digest" andThen
              sqlu"insert into refresh_tokens(digest,family) values ($n,$f::uuid)" andThen
              DBIO.successful(Some(UUID.fromString(owner)))
          case _ => sqlu"update families set revoked=true where id=$f::uuid" andThen DBIO.successful(None)
        }
    }
    db.run(action.transactionally)
  }
}
