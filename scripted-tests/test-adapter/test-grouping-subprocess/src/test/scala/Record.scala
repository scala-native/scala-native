package test

import java.io.File
import java.nio.file.Files

import scala.scalanative.posix.{signal, unistd}

/** Writes where a test ran: process id, GROUP env var, working directory and
 *  the live processes of other groups that ran before.
 */
object Record {
  def apply(testName: String): Unit = {
    val dir = new File(sys.env("RESULTS_DIR"))
    dir.mkdirs()
    val group = sys.env.getOrElse("GROUP", "")
    val othersAlive = for {
      file <- Option(dir.listFiles()).toSeq.flatten
      lines = Files.readAllLines(file.toPath).toArray.map(_.toString)
      if lines.exists(l =>
        l.startsWith("group=") && l != "group=" && l != s"group=$group"
      )
      pid <- lines.find(_.startsWith("pid=")).map(_.stripPrefix("pid=").toInt)
      if signal.kill(pid, 0) == 0
    } yield file.getName
    val content = Seq(
      s"pid=${unistd.getpid()}",
      s"group=$group",
      s"cwd=${new File(".").getCanonicalPath}",
      s"othersAlive=${othersAlive.mkString(",")}"
    ).mkString("\n")
    Files.write(new File(dir, testName).toPath, content.getBytes)
  }
}
