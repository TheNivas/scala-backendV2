package services

import javax.inject._
import play.api.Configuration
import play.api.inject.ApplicationLifecycle
import java.util.concurrent._
import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.CollectionConverters._
import scala.util.Using
import redis.clients.jedis.Jedis

@Singleton
class Limits @Inject() (c: Configuration, life: ApplicationLifecycle) {
  private val pool = new ThreadPoolExecutor(4, 4, 0L, TimeUnit.SECONDS, new ArrayBlockingQueue[Runnable](32))
  private val ec = ExecutionContext.fromExecutor(pool)
  life.addStopHook(() => Future.successful(pool.shutdown()))
  private val lua = Using.resource(scala.io.Source.fromResource("bucket.lua"))(_.mkString)
  private val uri = java.net.URI.create(c.get[String]("limits.uri"))
  def take(policy: String, key: String): Future[Long] = Future {
    val p = c.get[Configuration]("limits." + policy)
    val capacity = p.get[Int]("capacity")
    val rate = p.get[Double]("rate")
    val cost = p.get[Int]("cost")
    val ttl = p.get[Int]("ttl")
    require(rate > 0 && cost > 0 && capacity >= cost && ttl >= capacity / rate)
    Using.resource(new Jedis(uri, 500, 500)) { client =>
      client
        .eval(
          lua,
          List(s"limit:$policy:" + Opaque.digest(key)).asJava,
          List(capacity.toString, rate.toString, cost.toString, ttl.toString).asJava
        )
        .asInstanceOf[Number]
        .longValue
    }
  }(ec)
}
