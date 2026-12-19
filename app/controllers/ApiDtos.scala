package controllers
import play.api.libs.json.{Json, OWrites}
import java.util.UUID
object ApiDtos {
  case class Credentials(email: String, password: String, displayName: Option[String]) {
    override def toString = "Credentials(redacted)"
  }
  case class RefreshToken(refreshToken: String) { override def toString = "RefreshToken(redacted)" }
  case class TokenPair(
      accessToken: String,
      refreshToken: String,
      expiresIn: Int = 600,
      tokenType: String = "Bearer"
  ) { override def toString = "TokenPair(redacted)" }
  case class UploadRequest(size: Long, sha256: String)
  case class UploadReceipt(id: java.util.UUID, size: Long, sha256: String)
  case class Session(id: java.util.UUID, current: Boolean)
  implicit val credentialsReads: play.api.libs.json.Reads[Credentials] = Json.reads[Credentials]
  implicit val refreshReads: play.api.libs.json.Reads[RefreshToken] = Json.reads[RefreshToken]
  implicit val uploadReads: play.api.libs.json.Reads[UploadRequest] = Json.reads[UploadRequest]
  implicit val tokenWrites: play.api.libs.json.OWrites[TokenPair] = Json.writes[TokenPair]
  implicit val receiptWrites: play.api.libs.json.OWrites[UploadReceipt] = Json.writes[UploadReceipt]
  implicit val sessionWrites: play.api.libs.json.OWrites[Session] = Json.writes[Session]
  case class S3Grant(id: UUID, url: String, method: String, headers: Map[String, String], expires: Long) {
    override def toString = "S3Grant(redacted)"
  }
  implicit val writeS3Grant: OWrites[S3Grant] = Json.writes[S3Grant]
  case class S3Session(id: UUID, partSize: Long, partCount: Int, expires: Long)
  implicit val writeS3Session: OWrites[S3Session] = Json.writes[S3Session]
  case class UploadGrant(
      id: UUID,
      method: String,
      url: String,
      expires: Long,
      contentType: String,
      size: Long
  ) { override def toString = "UploadGrant(redacted)" }
  implicit val writeUploadGrant: OWrites[UploadGrant] = Json.writes[UploadGrant]
  case class PartReceipt(partNumber: Int, etag: String)
  implicit val writePartReceipt: OWrites[PartReceipt] = Json.writes[PartReceipt]
  case class JobReceipt(id: String)
  implicit val writeJobReceipt: OWrites[JobReceipt] = Json.writes[JobReceipt]
  case class Progress(processed: Long, state: String)
  implicit val writeProgress: OWrites[Progress] = Json.writes[Progress]
  case class Profile(id: UUID, displayName: String)
  implicit val writeProfile: OWrites[Profile] = Json.writes[Profile]
}
