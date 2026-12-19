package repositories

import domain.{Upload, Uploads}
import javax.inject._
import java.util.UUID
import play.api.db.slick.DatabaseConfigProvider
import slick.jdbc.PostgresProfile
import slick.jdbc.PostgresProfile.api._
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class UploadDao @Inject() (provider: DatabaseConfigProvider, config: play.api.Configuration)(implicit
    ec: ExecutionContext
) extends Uploads {
  private val ownerBudget = config.get[Long]("uploads.ownerBytes")
  require(ownerBudget >= config.get[Long]("uploads.maxBytes"))
  private val db = provider.get[PostgresProfile].db
  private type Row = (String, Long, String, Long)
  private def decode(id: UUID)(row: Row) = Upload(id, UUID.fromString(row._1), row._2, row._3, row._4)

  def reserve(file: Upload) = {
    val owner = file.owner.toString
    // Serialize quota checks across replicas for the same owner.
    db.run((for {
      _ <- sql"select id::text from users where id=$owner::uuid for update".as[String].head
      n <- sqlu"""insert into uploads(id,owner_id,bytes_expected,sha256,expires,discard_after)
        select ${file.id.toString}::uuid,$owner::uuid,${file.size},${file.sha256},to_timestamp(${file.expires}),to_timestamp(${file.expires})
        where (select count(*) from uploads where owner_id=$owner::uuid and state in ('PENDING','WRITING')
          and discard_after>now()) < 4
        and (select coalesce(sum(bytes_expected),0) from uploads where owner_id=$owner::uuid)
          + ${file.size} <= $ownerBudget"""
    } yield n == 1).transactionally)
  }
  def claim(id: UUID, expires: Long) = db
    .run(sql"""update uploads set state='WRITING',discard_after=now()+interval '2 hours'
    where id=${id.toString}::uuid and state='PENDING' and expires=to_timestamp($expires) and expires>now()
    returning owner_id::text,bytes_expected,sha256,extract(epoch from expires)::bigint""".as[Row].headOption)
    .map(_.map(decode(id)))
  def publish(id: UUID) = db
    .run(sqlu"""update uploads set state='READY',discard_after=now()+interval '24 hours'
    where id=${id.toString}::uuid and state='WRITING' and discard_after>now()""")
    .map(_ == 1)
  def fail(id: UUID) = db
    .run(sqlu"""update uploads set state='FAILED',discard_after=now()
    where id=${id.toString}::uuid and state='WRITING'""")
    .map(_ => ())
  def owned(id: UUID, owner: UUID) = db
    .run(sql"""select owner_id::text,bytes_expected,sha256,extract(epoch from expires)::bigint
    from uploads where id=${id.toString}::uuid and owner_id=${owner.toString}::uuid and state='READY'
    and (discard_after>now() or job_id is not null)""".as[Row].headOption)
    .map(_.map(decode(id)))
  def submit(id: UUID, owner: UUID): Future[Option[String]] = {
    val ref = id.toString
    val uid = owner.toString
    val job = UUID.randomUUID().toString
    // Colon is outside the public Idempotency-Key alphabet.
    val key = "upload:" + ref
    val locked = sql"""select job_id::text from uploads where id=$ref::uuid and owner_id=$uid::uuid
      and state='READY' and (discard_after>now() or job_id is not null) for update"""
      .as[Option[String]]
      .headOption
    val action: DBIO[Option[String]] = locked.flatMap {
      case None                 => DBIO.successful(None)
      case Some(Some(existing)) => DBIO.successful(Some(existing))
      case Some(None) =>
        sqlu"insert into jobs(id,owner_id,kind,input_ref,idem) values ($job::uuid,$uid::uuid,'IMPORT',$ref::uuid,$key)" andThen
          sqlu"update uploads set job_id=$job::uuid where id=$ref::uuid" andThen DBIO.successful(Some(job))
    }
    db.run(action.transactionally)
  }
}
