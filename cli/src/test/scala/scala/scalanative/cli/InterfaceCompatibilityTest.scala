package scala.scalanative.cli

import java.nio.charset.StandardCharsets

import scala.collection.mutable

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.cli.options.{LinkerOptions, PrinterOptions}

/** Checks the command line interface against the released one.
 *
 *  Each option listed in `cli/interface/<program>.txt` has to be accepted under
 *  every name with the same kind of argument. The check only drives the parser,
 *  so it does not depend on how options are implemented.
 */
class InterfaceCompatibilityTest {
  import InterfaceCompatibilityTest._

  @Test def linker(): Unit =
    check("scala-native-ld", LinkerOptions())(ScalaNativeLd.parse(_, _))

  @Test def printer(): Unit =
    check("scala-native-p", PrinterOptions())(ScalaNativeP.parse(_, _))
}

object InterfaceCompatibilityTest {
  sealed trait Kind
  case object Flag extends Kind
  case object Exit extends Kind
  case class Values(values: Seq[String]) extends Kind

  val BooleanValues =
    Seq("true", "false", "yes", "no", "1", "0", "TRUE", "No")

  case class Entry(names: Seq[String], kind: Kind, line: String)

  def readBaseline(program: String): Seq[Entry] = {
    val resource = s"/$program.txt"
    val stream = getClass.getResourceAsStream(resource)
    assertNotNull(s"Missing $resource", stream)
    val content =
      try new String(readAll(stream), StandardCharsets.UTF_8)
      finally stream.close()
    content.linesIterator
      .map(_.trim)
      .filter(line => line.nonEmpty && !line.startsWith("#"))
      .map(parseEntry)
      .toList
  }

  private def readAll(in: java.io.InputStream): Array[Byte] = {
    val out = new java.io.ByteArrayOutputStream()
    val buf = new Array[Byte](4096)
    var n = in.read(buf)
    while (n >= 0) { out.write(buf, 0, n); n = in.read(buf) }
    out.toByteArray
  }

  private def parseEntry(line: String): Entry = {
    def invalid = throw new AssertionError(s"Invalid baseline entry: $line")
    val (names, spec) = line.split(" : ", 2) match {
      case Array(n, s) => (n.split(' ').toList, s.split(' ').toList)
      case _           => invalid
    }
    val kind = spec match {
      case List("flag")                          => Flag
      case List("exit")                          => Exit
      case List("boolean")                       => Values(BooleanValues)
      case List("value", sample)                 => Values(Seq(sample))
      case "choice" :: values if values.nonEmpty => Values(values)
      case _                                     => invalid
    }
    Entry(names, kind, line)
  }

  /** Checks every baseline entry, reports all problems at once. */
  def check[C](program: String, default: C)(
      parse: (Seq[String], String => Unit) => Option[C]
  ): Unit = {
    val problems = mutable.ListBuffer.empty[String]

    def run(args: String*): (Option[C], Seq[String]) = {
      val warnings = mutable.ListBuffer.empty[String]
      val result = parse(args, warnings += _)
      (result, warnings.toList)
    }

    for {
      entry <- readBaseline(program)
      name <- entry.names
    } {
      def problem(msg: String) =
        problems += s"$name ($msg), from: ${entry.line}"
      entry.kind match {
        case Exit => () // terminates the process, tested in LinkerTest
        case Flag =>
          run(name) match {
            case (Some(c), Nil) if c != default => ()
            case (None, _)                      => problem("rejected")
            case (_, warnings)                  =>
              problem(s"not a flag ${warnings.mkString(", ")}")
          }
        case Values(values) =>
          // The value is consumed by the option, not taken as positional
          for {
            value <- values
            args <- Seq(
              Seq(name, value),
              Seq(s"$name=$value"),
              Seq(s"$name:$value")
            )
          } run(args: _*) match {
            case (Some(c), Nil) if !run(value)._1.contains(c) => ()
            case (None, _)     => problem(s"rejects ${args.mkString(" ")}")
            case (_, warnings) =>
              problem(
                s"does not take ${args.mkString(" ")} ${warnings.mkString(", ")}"
              )
          }
          // Released as a warning for unknown arguments, not an error
          run(name) match {
            case (None, _)                  => ()
            case (Some(_), w) if w.nonEmpty => ()
            case _ => problem("accepted without a value")
          }
      }
    }
    if (problems.nonEmpty)
      fail(
        s"$program is not compatible with its released interface:\n" +
          problems.mkString("  ", "\n  ", "")
      )
  }
}
