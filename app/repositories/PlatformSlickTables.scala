package repositories
import java.util.UUID
import slick.jdbc.PostgresProfile.api._
object PlatformSlickTables {
  final class Assignment(t: Tag) extends Table[(UUID, String)](t, "user_roles") {
    def userId = column[UUID]("user_id")
    def role = column[String]("role")
    def * = (userId, role)
  }
  val assignments = TableQuery[Assignment]
}
