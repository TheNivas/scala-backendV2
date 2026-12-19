import org.scalatest.funsuite.AnyFunSuite
import services.Tokens
import java.time.Instant
import java.util.UUID

class TokenSpec extends AnyFunSuite {
  test("reject premature, expired and foreign signatures") {
    def signer = new Tokens(
      play.api.Configuration(
        "jwt.key" ->
          java.util.Base64.getEncoder.encodeToString(services.Opaque.fresh().getBytes("UTF-8"))
      )
    )
    val t = signer
    val now = Instant.ofEpochSecond(1000000)
    val id = UUID.randomUUID()
    val access = t.issue(id, now)
    assert(t.verify(access, now).contains(id))
    assert(t.verify(access, now.minusSeconds(1)).isEmpty)
    assert(t.verify(access, now.plusSeconds(600)).isEmpty)
    assert(signer.verify(access, now).isEmpty)
  }
  test("reject signed tokens with wrong issuer, audience, subject or token kind") {
    import com.nimbusds.jose.{JWSAlgorithm, JWSHeader, JOSEObjectType}
    import com.nimbusds.jwt.{JWTClaimsSet, SignedJWT}
    val bytes = services.Opaque.fresh().getBytes("UTF-8")
    val tokens =
      new Tokens(play.api.Configuration("jwt.key" -> java.util.Base64.getEncoder.encodeToString(bytes)))
    val original = SignedJWT.parse(tokens.issue(UUID.randomUUID()))
    def signed(claims: JWTClaimsSet, kind: String = "at+jwt") = {
      val header = new JWSHeader.Builder(JWSAlgorithm.HS256).`type`(new JOSEObjectType(kind)).build()
      val jwt = new SignedJWT(header, claims)
      jwt.sign(new com.nimbusds.jose.crypto.MACSigner(bytes))
      jwt.serialize()
    }
    def copyClaims = new JWTClaimsSet.Builder(original.getJWTClaimsSet)
    assert(tokens.verify(signed(copyClaims.issuer("other").build())).isEmpty)
    assert(tokens.verify(signed(copyClaims.audience("other").build())).isEmpty)
    assert(tokens.verify(signed(copyClaims.subject("bad").build())).isEmpty)
    assert(tokens.verify(signed(copyClaims.build(), "JWT")).isEmpty)
  }
}
