import scala.scalanative.libc.stdlib
import scala.scalanative.unsafe._

object ThrowInMain {
  private val atExitCallback: CFuncPtr0[Unit] =
    CFuncPtr0.fromScalaFunction(() => System.err.println("atexit callback ran"))

  def main(args: Array[String]): Unit = {
    stdlib.atexit(atExitCallback)
    Runtime.getRuntime.addShutdownHook(
      new Thread(() => System.err.println("shutdown hook ran"))
    )
    throw new RuntimeException("boom")
  }
}
