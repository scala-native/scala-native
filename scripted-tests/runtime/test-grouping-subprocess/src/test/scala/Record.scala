package test

import java.io.File
import java.nio.file.Files

import scala.scalanative.posix.unistd

/** Writes where a test ran: process id, GROUP env var and working directory. */
object Record {
  def apply(testName: String): Unit = {
    val dir = new File(sys.env("RESULTS_DIR"))
    dir.mkdirs()
    val content = Seq(
      s"pid=${unistd.getpid()}",
      s"group=${sys.env.getOrElse("GROUP", "")}",
      s"cwd=${new File(".").getCanonicalPath}"
    ).mkString("\n")
    Files.write(new File(dir, testName).toPath, content.getBytes)
  }
}
