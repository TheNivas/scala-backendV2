package services

import domain._
import repositories.Refresh
import javax.inject._
import java.time.Instant
import java.util.UUID
import java.util.concurrent._
import play.api.inject.ApplicationLifecycle
import org.mindrot.jbcrypt.BCrypt
import scala.concurrent.{ExecutionContext, Future}

sealed trait Denial
case object Conflict extends Denial
case object Invalid extends Denial
case class Pair(access: String, refresh: String) { override def toString = "Pair(redacted)" }

@Singleton
class Auth @Inject() (
    users: Users,
    store: Refresh,
    tokens: Tokens,
    sessions: RedisSessionService,
    life: ApplicationLifecycle
)(implicit
    ec: ExecutionContext
) {
  private val pool = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.SECONDS, new ArrayBlockingQueue[Runnable](16))
  life.addStopHook(() => Future.successful(pool.shutdown()))
  private val crypto = ExecutionContext.fromExecutor(pool)
  private lazy val dummy = BCrypt.hashpw(Opaque.fresh(), BCrypt.gensalt(12))
  private def pair(u: User): Future[Either[Denial, Pair]] = {
    val raw = Opaque.fresh()
    val id = AccessIdentity(u.id, UUID.randomUUID(), UUID.randomUUID())
    val jwt = tokens.sign(id)
    store
      .start(u.id, Opaque.digest(raw), id.sid)
      .flatMap(_ => sessions.open(id))
      .map(ok => if (ok) Right(Pair(jwt, raw)) else Left(Invalid))
  }
  def register(email: String, name: String, password: String) = Future {
    BCrypt.hashpw(password, BCrypt.gensalt(12))
  }(crypto).flatMap { hash =>
    val now = Instant.now()
    users.create(User(UUID.randomUUID(), email, name, Some(hash), now, now)).flatMap {
      case Right(u) => pair(u)
      case Left(_)  => Future.successful(Left(Conflict))
    }
  }
  def login(email: String, password: String) = users.byEmail(email).flatMap { user =>
    Future {
      val hash = user.flatMap(_.passwordHash)
      if (BCrypt.checkpw(password, hash.getOrElse(dummy)) && hash.isDefined) user else None
    }(crypto).flatMap {
      case Some(u) => pair(u)
      case None    => Future.successful(Left(Invalid))
    }
  }
  def rotate(raw: String): Future[Either[Denial, Pair]] = {
    val digest = Opaque.digest(raw)
    val next = Opaque.fresh()
    store.family(digest).flatMap {
      case None => Future.successful(Left(Invalid))
      case Some((owner, sid)) =>
        store.consume(digest, Some(Opaque.digest(next))).flatMap {
          case Some(uid) if uid == owner =>
            val id = AccessIdentity(owner, sid, UUID.randomUUID())
            sessions.rotate(id).flatMap {
              case true  => Future.successful(Right(Pair(tokens.sign(id), next)))
              case false => store.revoke(owner, sid).map(_ => Left(Invalid))
            }
          case _ => sessions.revoke(owner, sid).map(_ => Left(Invalid))
        }
    }
  }
  def revoke(owner: UUID, sid: UUID) =
    sessions.revoke(owner, sid).flatMap(ok => store.revoke(owner, sid).map(_ => ok))
  def logout(raw: String) = store.family(Opaque.digest(raw)).flatMap {
    case Some((owner, sid)) => revoke(owner, sid)
    case None               => Future.successful(false)
  }
}
