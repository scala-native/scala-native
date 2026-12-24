import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.unistd

object Test {
  def main(args: Array[String]): Unit = {
    if (!LinktimeInfo.isWindows) {
      Runtime.getRuntime.addShutdownHook(
        new Thread(() => println("hook: unwound"))
      )
      println("ready")
      while (true) unistd.pause()
    }
  }
}
