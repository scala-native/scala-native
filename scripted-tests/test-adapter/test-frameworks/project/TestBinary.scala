import java.io.File

import scala.sys.process._

/** Runs a test binary directly, without sbt */
class TestBinary(binary: File) {
  def run(env: (String, String)*)(args: String*): TestBinary.Output = {
    val out, err = Seq.newBuilder[String]
    val command = binary.getAbsolutePath +: args
    val exitCode = Process(command, None, env :+ ("NO_COLOR" -> "1"): _*)
      .!(ProcessLogger(line => out += line, line => err += line))
    TestBinary.Output(exitCode, out.result(), err.result())
  }
}

object TestBinary {
  case class Output(exitCode: Int, out: Seq[String], err: Seq[String]) {
    def total: Option[String] = out.find(_.startsWith("Total: "))

    def check(cond: Boolean, msg: String): Unit =
      assert(
        cond,
        s"$msg\nexit code: $exitCode\n${(out ++ err).mkString("\n")}"
      )
  }
}
