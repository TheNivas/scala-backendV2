package domain

sealed abstract class S3Mode(val name: String)
object S3Mode {
  case object Direct extends S3Mode("direct")
  case object Presigned extends S3Mode("presigned")
  case object Multipart extends S3Mode("multipart")
}
case class S3Object(
    file: Upload,
    bucket: String,
    mode: S3Mode,
    uploadId: Option[String] = None,
    etag: Option[String] = None
) {
  def key: String = s"platform/${file.owner}/${file.id}"
  def partSize: Long = 8L * 1024 * 1024
  def parts: Int = ((file.size - 1) / partSize + 1).toInt
  def length(n: Int): Long = math.min(partSize, file.size - (n - 1L) * partSize)
  override def toString: String = s"S3Object(${file.id})"
}
