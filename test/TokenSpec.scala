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
}
