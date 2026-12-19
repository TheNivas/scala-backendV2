package services

import java.util.{Base64, UUID}
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.time.Instant
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject._
import play.api.Configuration

@Singleton
class UploadSigner @Inject() (config: Configuration) {
  private lazy val key = {
    val bytes = config.get[String]("uploads.signingKey").getBytes(UTF_8)
    require(bytes.length >= 32, "Upload signing key must have at least 32 bytes")
    new SecretKeySpec(bytes, "HmacSHA256")
  }
  private def sign(id: UUID, expiry: Long) = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(key)
    val canonical = s"platform-upload-v1\nPUT\n/api/v1/uploads/$id\n$expiry"
    Base64.getUrlEncoder.withoutPadding.encodeToString(mac.doFinal(canonical.getBytes(UTF_8)))
  }
  def url(file: domain.Upload): String = {
    val origin = config.get[String]("uploads.origin").stripSuffix("/")
    val uri = java.net.URI.create(origin)
    require(
      uri.getHost != null && uri.getRawUserInfo == null && uri.getRawQuery == null &&
        uri.getRawFragment == null && uri.getRawPath.isEmpty &&
        (uri.getScheme == "https" || (uri.getScheme == "http" && Set("localhost", "127.0.0.1", "[::1]")(
          uri.getHost
        ))),
      "Upload origin must be HTTPS or local loopback"
    )
    s"$origin/api/v1/uploads/${file.id}?expires=${file.expires}&signature=${sign(file.id, file.expires)}"
  }
  def valid(id: UUID, expiry: Long, sig: String): Boolean =
    expiry > Instant.now().getEpochSecond && sig.length == 43 &&
      MessageDigest.isEqual(sign(id, expiry).getBytes(UTF_8), sig.getBytes(UTF_8))
}
