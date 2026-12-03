import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe._

@extern
object Kernel32 {
  def GetConsoleWindow(): Ptr[Byte] = extern
}

object Main {
  def main(args: Array[String]): Unit = {
    println("args: " + args.mkString("|"))
    if (LinktimeInfo.isWindows)
      println("console: " + (Kernel32.GetConsoleWindow() != null))
    var fromThread = ""
    val thread = new Thread(() => fromThread = "thread joined")
    thread.start()
    thread.join()
    println(fromThread)
    System.err.println("stderr works")
    System.exit(args.head.toInt)
  }
}
