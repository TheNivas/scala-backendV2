package services

import java.util.{UUID, Date, Base64}
import java.security.{SecureRandom, MessageDigest}
import java.time.Instant
import javax.inject._
import com.nimbusds.jose.{JOSEObjectType, JWSHeader, JWSAlgorithm}
import com.nimbusds.jose.crypto._
import com.nimbusds.jwt._
import play.api.Configuration
import scala.util.Try

object Opaque {
  private val random = new SecureRandom()
  private def encode(bytes: Array[Byte]) = Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)
  def fresh(): String = encode({ val b = new Array[Byte](32); random.nextBytes(b); b })
  def digest(s: String): String = encode(MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8")))
}

@Singleton
class Tokens @Inject() (config: Configuration) {
  private lazy val key = {
    val bytes = Base64.getDecoder.decode(config.get[String]("jwt.key"))
    require(bytes.length >= 32)
    bytes
  }
  private val kind = new JOSEObjectType("at+jwt")
  private val issuer = "platform"
  private val audience = "platform-api"
  def issue(id: UUID, now: Instant = Instant.now()): String = {
    val jwt = new SignedJWT(
      new JWSHeader.Builder(JWSAlgorithm.HS256).`type`(kind).build(),
      new JWTClaimsSet.Builder()
        .issuer(issuer)
        .audience(audience)
        .subject(id.toString)
        .issueTime(Date.from(now))
        .notBeforeTime(Date.from(now))
        .expirationTime(Date.from(now.plusSeconds(600)))
        .jwtID(UUID.randomUUID().toString)
        .build()
    )
    jwt.sign(new MACSigner(key))
    jwt.serialize()
  }
  def verify(raw: String, now: Instant = Instant.now()): Option[UUID] = Try {
    val jwt = SignedJWT.parse(raw)
    require(jwt.getHeader.getAlgorithm == JWSAlgorithm.HS256 && jwt.getHeader.getType == kind)
    require(jwt.verify(new MACVerifier(key)))
    val c = jwt.getJWTClaimsSet
    require(c.getIssuer == issuer && c.getAudience == java.util.List.of(audience))
    require(now.isBefore(c.getExpirationTime.toInstant) && !now.isBefore(c.getNotBeforeTime.toInstant))
    UUID.fromString(c.getSubject)
  }.toOption
}
