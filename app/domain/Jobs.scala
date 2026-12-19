package domain

case class Lease(id: String, kind: String, ref: String, fence: Long, attempt: Int)
case class Job(id: String, kind: String, state: String, processed: Long, attempts: Int, error: Option[String])
object Jobs {
  def csv(k: String, v: String): String = {
    val safe = if (v.trim.headOption.exists("=+-@".contains(_))) "'" + v else v
    s"$k,$safe\r\n"
  }
}
