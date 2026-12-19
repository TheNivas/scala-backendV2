package domain
sealed abstract class Privilege(val key: String)
object Privilege {
  case object Profile extends Privilege("profile.read")
  case object JobsOwn extends Privilege("jobs.own")
  case object UploadsOwn extends Privilege("uploads.own")
  case object Manage extends Privilege("jobs.manage.all")
  case object ReadAll extends Privilege("jobs.read.all")
  case object RolesWrite extends Privilege("roles.write")
}
sealed abstract class Role(val name: String, val privileges: Set[Privilege])
object Role {
  import Privilege._
  case object Member extends Role("user", Set(Profile, JobsOwn, UploadsOwn))
  case object Admin extends Role("admin", Set(RolesWrite, Manage))
  case object Operator extends Role("operator", Set(Manage))
  case object Auditor extends Role("auditor", Set(ReadAll))
  lazy val catalog = List(Member, Admin, Operator, Auditor).map(r => r.name -> r).toMap
  def resolve(names: Seq[String]): Set[Privilege] = names.flatMap(catalog.get).flatMap(_.privileges).toSet
}
