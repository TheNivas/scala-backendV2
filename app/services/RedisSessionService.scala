package services
import java.util.UUID
import javax.inject._
import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.CollectionConverters._
import scala.util.Using

case class AccessIdentity(owner: UUID, sid: UUID, jti: UUID)
@Singleton
class RedisSessionService @Inject() (config: play.api.Configuration, redis: RedisExecutor)(implicit
    ec: ExecutionContext
) {
  private val cap = config.get[Int]("sessions.maxDevices")
  require(cap >= 1 && cap <= 100)
  private val script = Using.resource(scala.io.Source.fromResource("sessions.lua"))(_.mkString)
  private def execute(owner: UUID, op: String, sid: String = "", jti: String = "") = redis.withClient(
    _.eval(
      script,
      List(s"sessions:{$owner}", s"devices:{$owner}").asJava,
      List(op, sid, jti, cap.toString).asJava
    )
  )
  private def action(id: AccessIdentity, op: String): Future[Boolean] =
    execute(id.owner, op, id.sid.toString, id.jti.toString).map(_ == 1L)
  def open(id: AccessIdentity) = action(id, "open")
  def rotate(id: AccessIdentity) = action(id, "rotate")
  def active(id: AccessIdentity) = action(id, "check")
  def revoke(owner: UUID, sid: UUID) = execute(owner, "remove", sid.toString).map(_ == 1L)
  def list(owner: UUID) =
    execute(owner, "list").map(_.asInstanceOf[java.util.List[String]].asScala.toVector.map(UUID.fromString))
}
