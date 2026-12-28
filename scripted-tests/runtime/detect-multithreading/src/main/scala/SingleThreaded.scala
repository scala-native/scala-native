import scala.scalanative.libc.stdio._
import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled
import scala.scalanative.unsafe._

object SingleThreaded {
  def main(args: Array[String]): Unit = {
    assert(isMultithreadingEnabled == false)
    println("Hello world")

    // Monitors are elided, but the argument is still checked
    val lock = new Object
    assert(!lock.synchronized(Thread.holdsLock(lock)))
    val thrown =
      try { Thread.holdsLock(null); false }
      catch { case _: NullPointerException => true }
    assert(thrown)
  }
}
