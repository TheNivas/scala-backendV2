package services

import akka.stream.scaladsl.{Flow, Sink, Source}
import akka.util.ByteString
import domain.Upload
import java.security.MessageDigest
import javax.inject._
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration._

trait UploadStorage {
  def sink(file: Upload): Sink[ByteString, Future[Boolean]]
  def read(ref: String): Source[ByteString, _]
}

@Singleton
class PostgresStorage @Inject() (db: repositories.JobsDao, uploads: repositories.UploadDao, s3: S3Store)(
    implicit ec: ExecutionContext
) extends UploadStorage {
  // A fresh digest belongs exclusively to one materialized upload.
  def sink(file: Upload): Sink[ByteString, Future[Boolean]] = {
    val digest = MessageDigest.getInstance("SHA-256")
    Flow[ByteString]
      .idleTimeout(45.seconds)
      .completionTimeout(90.minutes)
      .limitWeighted(file.size)(_.length.toLong)
      .filter(_.nonEmpty)
      .groupedWeightedWithin(65536L, 1.second)(_.length.toLong)
      .map(_.foldLeft(ByteString.empty)(_ ++ _))
      .zipWithIndex
      .mapAsync(1) { case (chunk, n) =>
        val bytes = chunk.toArray
        digest.update(bytes)
        db.chunk(file.id.toString, n, bytes).map(_ => bytes.length)
      }
      .toMat(Sink.fold[Long, Int](0L)(_ + _))(akka.stream.scaladsl.Keep.right)
      .mapMaterializedValue(
        _.map(n => n == file.size && java.util.HexFormat.of().formatHex(digest.digest()) == file.sha256)
      )
  }
  def read(ref: String) = Source.future(uploads.location(java.util.UUID.fromString(ref))).flatMapConcat {
    case Some(o) => s3.read(o)
    case None => Source.unfoldAsync(0L)(n => db.input(ref, n).map(_.map(bytes => (n + 1, ByteString(bytes)))))
  }
}
