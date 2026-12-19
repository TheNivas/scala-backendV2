package repositories

import javax.inject._
import java.util.UUID
import play.api.db.slick.DatabaseConfigProvider
import slick.jdbc.PostgresProfile
import slick.jdbc.PostgresProfile.api._
import scala.concurrent.ExecutionContext

@Singleton
class Roles @Inject() (p: DatabaseConfigProvider)(implicit ec: ExecutionContext) {
  private val db = p.get[PostgresProfile].db
  private def permissions(id: UUID) =
    PlatformSlickTables.assignments.filter(_.userId === id).map(_.role).result.map(domain.Role.resolve)
  def privileges(id: UUID) = db.run(permissions(id))
  def grants(id: UUID) = privileges(id).map(_.map(_.key))
  def change(actor: UUID, target: UUID, role: String, add: Boolean) = {
    val uid = target.toString
    val event = s"actor=$actor grant=$add role=$role"
    db.run((for {
      _ <- sql"select pg_advisory_xact_lock(43781)::text".as[String]
      perms <- permissions(actor)
      n <-
        if (
          !perms.contains(domain.Privilege.RolesWrite) || actor == target || !domain.Role.catalog
            .get(role)
            .exists(_ != domain.Role.Member)
        )
          DBIO.successful(0)
        else if (add)
          sqlu"insert into user_roles select id,$role from users where id=$uid::uuid on conflict do nothing"
        else sqlu"delete from user_roles where user_id=$uid::uuid and role=$role"
      _ <-
        if (n == 1) sqlu"insert into account_events(user_id,event) values ($uid::uuid,$event)"
        else DBIO.successful(0)
    } yield n == 1).transactionally)
  }
}
