import scala.scalanative.posix.sys.resource._
import scala.scalanative.posix.sys.resourceOps._
import scala.scalanative.unsafe._

object Main {
  def main(args: Array[String]): Unit = Zone.acquire { implicit z =>
    val rl = alloc[rlimit]()
    assert(getrlimit(RLIMIT_NOFILE, rl) == 0)
    val unlimited = RLIM_INFINITY
    def show(v: rlim_t) = if (v == unlimited) "unlimited" else v.toString
    println(s"soft=${show(rl.rlim_cur)} hard=${show(rl.rlim_max)}")
  }
}
