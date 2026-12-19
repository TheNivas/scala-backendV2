package services

import akka.stream.scaladsl.Source
import akka.util.ByteString
import domain.{S3Mode, S3Object}
import java.net.URI
import java.nio.file.Path
import java.security.{DigestInputStream, MessageDigest}
import java.time.{Duration, Instant}
import java.util.{Base64, HexFormat}
import java.util.concurrent.{ArrayBlockingQueue, ThreadPoolExecutor, TimeUnit}
import javax.inject._
import play.api.Configuration
import play.api.inject.ApplicationLifecycle
import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.CollectionConverters._
import scala.util.Using
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.{S3Client, S3Configuration}
import software.amazon.awssdk.services.s3.model.{S3Object => _, _}
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import software.amazon.awssdk.services.s3.presigner.model._

case object InvalidObject extends RuntimeException("Content verification failed")
case object MissingParts extends RuntimeException("Upload incomplete")
case class SignedPut(url: String, headers: Map[String, String], expires: Long) {
  override def toString = "SignedPut(redacted)"
}

@Singleton
class S3Store @Inject() (c: Configuration, life: ApplicationLifecycle)(implicit ec: ExecutionContext) {
  val enabled = c.get[Boolean]("s3.enabled")
  lazy val bucket = c.get[String]("s3.bucket")
  private val pool = new ThreadPoolExecutor(4, 4, 0L, TimeUnit.SECONDS, new ArrayBlockingQueue[Runnable](16))
  private val io = ExecutionContext.fromExecutor(pool)
  private val credentials = DefaultCredentialsProvider.builder().build()
  private lazy val endpoint = c.getOptional[String]("s3.endpoint").map { value =>
    val uri = URI.create(value)
    require(
      uri.getHost != null && uri.getUserInfo == null && uri.getQuery == null && uri.getFragment == null &&
        (uri.getScheme == "https" || (uri.getScheme == "http" && Set("localhost", "127.0.0.1", "[::1]")(
          uri.getHost
        )))
    )
    uri
  }
  private lazy val region = Region.of(c.get[String]("s3.region"))
  private lazy val settings = S3Configuration
    .builder()
    .pathStyleAccessEnabled(c.get[Boolean]("s3.pathStyle"))
    .chunkedEncodingEnabled(false)
    .build()
  private lazy val client = {
    val builder = S3Client
      .builder()
      .region(region)
      .serviceConfiguration(settings)
      .credentialsProvider(credentials)
      .httpClientBuilder(
        UrlConnectionHttpClient
          .builder()
          .connectionTimeout(Duration.ofSeconds(3))
          .socketTimeout(Duration.ofSeconds(45))
      )
      .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
      .overrideConfiguration(
        software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
          .builder()
          .apiCallTimeout(Duration.ofMinutes(5))
          .build()
      )
    endpoint.foreach(builder.endpointOverride)
    builder.build()
  }
  private lazy val signer = {
    val builder =
      S3Presigner.builder().region(region).serviceConfiguration(settings).credentialsProvider(credentials)
    endpoint.foreach(builder.endpointOverride)
    builder.build()
  }
  if (enabled) { require(bucket.nonEmpty); region; endpoint }
  life.addStopHook(() =>
    Future {
      if (enabled) { client.close(); signer.close() }
      credentials.close()
      pool.shutdown()
    }(io)
  )

  private def call[A](o: S3Object)(f: => A): Future[A] = Future {
    require(enabled && o.bucket == bucket)
    f
  }(io)
  private def uploadId(o: S3Object) = o.uploadId.getOrElse(throw MissingParts)
  private def putRequest(o: S3Object) = PutObjectRequest
    .builder()
    .bucket(o.bucket)
    .key(o.key)
    .contentType("application/octet-stream")
    .contentLength(o.file.size)
    .ifNoneMatch("*")
    .checksumSHA256(Base64.getEncoder.encodeToString(HexFormat.of().parseHex(o.file.sha256)))
    .build()
  private def partRequest(o: S3Object, n: Int) = UploadPartRequest
    .builder()
    .bucket(o.bucket)
    .key(o.key)
    .uploadId(uploadId(o))
    .partNumber(n)
    .contentLength(o.length(n))
    .build()
  def sign(o: S3Object, part: Option[Int]) = call(o) {
    val seconds = math.min(900L, o.file.expires - Instant.now().getEpochSecond)
    if (seconds <= 0) throw MissingParts
    val duration = Duration.ofSeconds(seconds)
    val signed = part match {
      case None =>
        signer.presignPutObject(
          PutObjectPresignRequest
            .builder()
            .signatureDuration(duration)
            .putObjectRequest(putRequest(o))
            .build()
        )
      case Some(n) =>
        signer.presignUploadPart(
          UploadPartPresignRequest
            .builder()
            .signatureDuration(duration)
            .uploadPartRequest(partRequest(o, n))
            .build()
        )
    }
    val headers = signed
      .signedHeaders()
      .asScala
      .collect {
        case (k, vs) if !k.equalsIgnoreCase("host") => k -> vs.asScala.mkString(",")
      }
      .toMap
    require(headers.keys.exists(_.equalsIgnoreCase("content-length")))
    SignedPut(signed.url().toString, headers, signed.expiration().getEpochSecond)
  }
  def start(o: S3Object) = call(o) {
    client
      .createMultipartUpload(
        CreateMultipartUploadRequest
          .builder()
          .bucket(o.bucket)
          .key(o.key)
          .contentType("application/octet-stream")
          .build()
      )
      .uploadId()
  }
  private def digest(stream: java.io.InputStream): String = Using.resource(stream) { in =>
    val sha = MessageDigest.getInstance("SHA-256")
    new DigestInputStream(in, sha).transferTo(java.io.OutputStream.nullOutputStream())
    HexFormat.of().formatHex(sha.digest())
  }
  def put(o: S3Object, path: Path) = call(o) {
    if (digest(java.nio.file.Files.newInputStream(path)) != o.file.sha256) throw InvalidObject
    client.putObject(putRequest(o), RequestBody.fromFile(path)).eTag()
  }
  def part(o: S3Object, n: Int, path: Path) = call(o) {
    client.uploadPart(partRequest(o, n), RequestBody.fromFile(path)).eTag()
  }
  private def assemble(o: S3Object): Unit = {
    val list = ListPartsRequest.builder().bucket(o.bucket).key(o.key).uploadId(uploadId(o)).build()
    val parts = client.listPartsPaginator(list).parts().asScala.toVector.sortBy(_.partNumber())
    if (
      parts.size != o.parts || parts.zipWithIndex.exists { case (p, i) =>
        p.partNumber() != i + 1 || p.size() != o.length(i + 1)
      }
    ) throw MissingParts
    val completed = parts.map(p => CompletedPart.builder().partNumber(p.partNumber()).eTag(p.eTag()).build())
    client.completeMultipartUpload(
      CompleteMultipartUploadRequest
        .builder()
        .bucket(o.bucket)
        .key(o.key)
        .uploadId(uploadId(o))
        .ifNoneMatch("*")
        .multipartUpload(
          CompletedMultipartUpload
            .builder()
            .parts(completed.asJava)
            .build()
        )
        .build()
    )
    ()
  }
  def verify(o: S3Object) = call(o) {
    if (o.mode == S3Mode.Multipart) {
      try assemble(o)
      catch { case e: S3Exception if e.statusCode() == 404 => () } // retry after completion response loss
    }
    val request = GetObjectRequest.builder().bucket(o.bucket).key(o.key).build()
    Using.resource(client.getObject(request)) { body =>
      val head = body.response()
      if (head.contentLength() != o.file.size || digest(body) != o.file.sha256) throw InvalidObject
      head.eTag()
    }
  }
  def abort(o: S3Object) = call(o) {
    o.uploadId.foreach { remote =>
      try
        client.abortMultipartUpload(
          AbortMultipartUploadRequest.builder().bucket(o.bucket).key(o.key).uploadId(remote).build()
        )
      catch { case e: S3Exception if e.statusCode() == 404 => () }
    }
  }
  def remove(o: S3Object) = abort(o).flatMap(_ =>
    call(o) {
      client.deleteObject(DeleteObjectRequest.builder().bucket(o.bucket).key(o.key).build())
      ()
    }
  )
  def read(o: S3Object) = Source.unfoldAsync(0L) { offset =>
    if (offset >= o.file.size) Future.successful(None)
    else
      call(o) {
        val end = math.min(o.file.size, offset + 1024 * 1024) - 1
        val result = client.getObjectAsBytes(
          GetObjectRequest
            .builder()
            .bucket(o.bucket)
            .key(o.key)
            .ifMatch(o.etag.getOrElse(throw MissingParts))
            .range(s"bytes=$offset-$end")
            .build()
        )
        val bytes = ByteString(result.asByteArrayUnsafe())
        require(bytes.length == end - offset + 1)
        Some((end + 1, bytes))
      }
  }
}
