package repositories

import java.util.UUID
import javax.inject._
import play.api.db.slick.DatabaseConfigProvider
import slick.jdbc.PostgresProfile
import slick.jdbc.PostgresProfile.api._
import scala.concurrent.{ExecutionContext, Future}

trait Sessions {
  def begin(state: String, binding: String, nonce: String, verifier: String): Future[Int]
  def take(state: String, binding: String): Future[Option[(String, String)]]
  def open(issuer: String, subject: String, key: String): Future[Int]
  def lookup(key: String): Future[Option[String]]
  def end(key: String): Future[Int]
}
@Singleton
class SessionDao @Inject() (p: DatabaseConfigProvider)(implicit ec: ExecutionContext) extends Sessions {
  private val db = p.get[PostgresProfile].db
  def begin(state: String, binding: String, nonce: String, verifier: String) =
    db.run(
      sqlu"insert into oidc_login(state,binding,nonce,verifier) values ($state,$binding,$nonce,$verifier)"
    )
  def take(state: String, binding: String) =
    db.run(
      sql"delete from oidc_login where state=$state and binding=$binding and expires>now() returning nonce,verifier"
        .as[(String, String)]
        .headOption
    )
  def open(issuer: String, subject: String, key: String) = {
    val id = UUID.randomUUID().toString
    val email = id + "@oidc.invalid"
    val action = for {
      _ <- sql"select pg_advisory_xact_lock(hashtext($issuer),hashtext($subject))::text".as[String]
      existing <- sql"select user_id::text from identities where issuer=$issuer and subject=$subject"
        .as[String]
        .headOption
      uid <- existing match {
        case Some(found) => DBIO.successful(found)
        case None =>
          sqlu"insert into users(id,email,display_name) values ($id::uuid,$email,'Browser user')" andThen
            sqlu"insert into identities values ($issuer,$subject,$id::uuid)" andThen DBIO.successful(id)
      }
      n <- sqlu"insert into sessions(digest,user_id) values ($key,$uid::uuid)"
    } yield n
    db.run(action.transactionally)
  }
  def lookup(key: String) =
    db.run(sql"select user_id::text from sessions where digest=$key and expires>now()".as[String].headOption)
  def end(key: String) = db.run(sqlu"delete from sessions where digest=$key")
}
