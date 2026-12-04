import scala.scalanative.unsafe._

object libtest {
  class ScalaBoom(msg: String) extends IllegalStateException(msg)

  @noinline def boom(): Int = throw new ScalaBoom("boom from Scala")

  @exported("sn_throwing")
  def throwing(): Int = boom()
}
