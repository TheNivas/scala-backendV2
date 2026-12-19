package repositories

import domain.{Lease, Job}
import javax.inject._
import java.util.UUID
import play.api.db.slick.DatabaseConfigProvider
import slick.jdbc.PostgresProfile
import slick.jdbc.PostgresProfile.api._
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration._

@Singleton
class JobsDao @Inject() (p: DatabaseConfigProvider)(implicit ec: ExecutionContext) {
  private val db = p.get[PostgresProfile].db
  private implicit val putBytes: slick.jdbc.SetParameter[Array[Byte]] =
    slick.jdbc.SetParameter((b, p) => p.setBytes(b))
  private implicit val getBytes: slick.jdbc.GetResult[Array[Byte]] = slick.jdbc.GetResult(_.nextBytes())
  private val worker = UUID.randomUUID().toString
  def backlog() = db.run(sql"select count(*) from jobs where state='QUEUED'".as[Long].head)
  def chunk(ref: String, n: Long, data: Array[Byte]) =
    db.run(sqlu"insert into chunks(ref,seq,data) values ($ref::uuid,$n,$data)")
  def cleanup() = db.run((for {
    _ <- sqlu"delete from uploads where s3_mode is null and job_id is null and discard_after<=now()"
    n <- sqlu"""delete from chunks c where created < now()-interval '1 hour'
      and not exists(select from uploads where id=c.ref)
      and not exists(select from jobs where input_ref=c.ref)"""
  } yield n).transactionally)
  def enqueue(owner: String, kind: String, ref: String, key: String) = {
    val id = UUID.randomUUID().toString
    db.run(sql"""insert into jobs(id,owner_id,kind,input_ref,idem)
      select $id::uuid,$owner::uuid,$kind,$ref::uuid,$key
      where $kind='IMPORT' or exists(select from jobs where owner_id=$owner::uuid and id=$ref::uuid
      and state='COMPLETED' and kind='IMPORT')
      on conflict(owner_id,idem) do update set idem=excluded.idem
      returning id::text""".as[String].headOption)
  }
  def list(owner: String, all: Boolean, id: Option[String], offset: Int, limit: Int) = {
    val filter = id.getOrElse("")
    db.run(
      sql"""select id::text,kind,state,processed,attempts,error from jobs
      where (owner_id=$owner::uuid or $all) and ($filter='' or id::text=$filter)
      order by created desc,id limit ${limit.min(100).max(1)} offset ${offset.max(0)}"""
        .as[(String, String, String, Long, Int, Option[String])]
    ).map(_.map(Job.tupled))
  }
  def change(owner: String, all: Boolean, id: String, retry: Boolean) =
    db.run(
      if (retry) sqlu"""update jobs set state='QUEUED',eligible=now(),attempts=0,error=null,updated=now()
      where id=$id::uuid and (owner_id=$owner::uuid or $all) and state='FAILED'"""
      else sqlu"""update jobs set state='CANCELLED',updated=now(),fence=fence+1
      where id=$id::uuid and (owner_id=$owner::uuid or $all) and state in ('QUEUED','RUNNING')"""
    )
  def claim(): Future[Option[Lease]] = db
    .run(
      sql"""with candidate as (
      select id from jobs where (state='QUEUED' and eligible<=now()) or
        (state='RUNNING' and lease_until<now()) order by eligible,id for update skip locked limit 1)
    update jobs j set state='RUNNING',worker=$worker::uuid,lease_until=now()+interval '30 seconds',
       heartbeat=now(),updated=now(),attempts=attempts+1,fence=fence+1,error=null
    from candidate c where j.id=c.id returning j.id::text,kind,input_ref::text,fence,attempts"""
        .as[(String, String, String, Long, Int)]
        .headOption
    )
    .map(_.map(Lease.tupled))
  def heartbeat(l: Lease) =
    db.run(sqlu"""update jobs set lease_until=now()+interval '30 seconds',heartbeat=now()
    where id=${l.id}::uuid and state='RUNNING' and fence=${l.fence} and lease_until>now()""")
  def input(ref: String, n: Long) =
    db.run(sql"select data from chunks where ref=$ref::uuid and seq=$n".as[Array[Byte]].headOption)
  def rows(ref: String, n: Long) =
    db.run(sql"""select name,value from job_rows where job=$ref::uuid and seq>=$n
    order by seq limit 500""".as[(String, String)])
  def writeBatch(l: Lease, offset: Long, batch: Vector[(String, String)]) = {

    val save = SimpleDBIO[Unit] { ctx =>
      scala.util.Using.resource(
        ctx.connection.prepareStatement(
          "insert into job_rows values (?::uuid,?,?,?) on conflict(job,seq) do update set name=excluded.name,value=excluded.value where (job_rows.name,job_rows.value) is distinct from (excluded.name,excluded.value)"
        )
      ) { ps =>
        batch.zipWithIndex.foreach { case ((k, v), i) =>
          ps.setString(1, l.id); ps.setLong(2, offset + i); ps.setString(3, k); ps.setString(4, v);
          ps.addBatch()
        }
        ps.executeBatch()
        ()
      }
    }
    db.run((for {
      valid <- sql"""select 1 from jobs where id=${l.id}::uuid and state='RUNNING'
        and fence=${l.fence} and lease_until>now() for share""".as[Int].headOption
      _ <- if (valid.isDefined) save else DBIO.failed(new IllegalStateException("lost lease"))
    } yield offset + batch.size).transactionally)
  }
  def updateProgress(l: Lease, end: Long) = db
    .run(sqlu"""update jobs set processed=greatest(processed,$end),updated=now(),heartbeat=now(),
        lease_until=now()+interval '30 seconds' where id=${l.id}::uuid and state='RUNNING'
        and fence=${l.fence} and lease_until>now()""")
    .map(n => if (n != 1) throw new IllegalStateException("lost lease"))
  def write(l: Lease, offset: Long, batch: Vector[(String, String)]) =
    writeBatch(l, offset, batch).flatMap(updateProgress(l, _))
  def finish(l: Lease, success: Boolean, transient: Boolean = false) = {
    val state = if (success) "COMPLETED" else if (transient && l.attempt < 3) "QUEUED" else "FAILED"
    val delay = if (state == "QUEUED") (1 << l.attempt) + scala.util.Random.nextDouble() else 0.0
    val error = if (success) "" else if (transient) "dependency unavailable" else "processing failed"
    db.run(sqlu"""update jobs set state=$state,error=nullif($error,''),updated=now(),
      eligible=now()+$delay*interval '1 second',lease_until=null
      where id=${l.id}::uuid and state='RUNNING' and fence=${l.fence} and lease_until>now()""")
  }
}
