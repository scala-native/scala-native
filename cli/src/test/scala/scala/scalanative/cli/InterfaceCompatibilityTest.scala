package scala.scalanative.cli

import java.nio.charset.StandardCharsets

import scala.collection.mutable

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.cli.options.{LinkerOptions, PrinterOptions}
import scala.scalanative.cli.settings.{Setting, Settings}

/** Checks the command line interface against the released one.
 *
 *  Each option listed in `cli/interface/<program>.txt` has to be accepted under every name with the same kind of
 *  argument. The check only drives the parser, so it does not depend on how options are implemented.
 */
class InterfaceCompatibilityTest {
  import InterfaceCompatibilityTest._

  @Test def linker(): Unit =
    check("scala-native-ld", LinkerOptions())(ScalaNativeLd.parse(_, _))

  @Test def printer(): Unit =
    check("scala-native-p", PrinterOptions())(ScalaNativeP.parse(_, _))

  @Test def linkerOptionsAreRecorded(): Unit =
    checkRecorded("scala-native-ld", ScalaNativeLd.settings)

  @Test def printerOptionsAreRecorded(): Unit =
    checkRecorded("scala-native-p", ScalaNativeP.settings)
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

  /** Every declared option has to be recorded in the baseline with the same kind, so that it is checked once released.
   */
  def checkRecorded[C](program: String, settings: Settings[C]): Unit = {
    val baseline = readBaseline(program)
    val recorded = baseline.flatMap(e => e.names.map(_ -> e.kind)).toMap
    val problems = for {
      setting <- settings.settings
      name <- setting.names
      problem <- (setting, recorded.get(name)) match {
        case (_, None)                              => Some(s"$name is not recorded")
        case (_: Setting.Flag[_], Some(Flag))       => None
        case (_: Setting.Exit[_], Some(Exit))       => None
        case (_: Setting.Value[_], Some(Values(_))) => None
        case (_, Some(kind))                        => Some(s"$name is recorded as $kind")
      }
    } yield problem
    val usage = settings.usage.split("[\\s,]+").toSet
    val undocumented =
      recorded.keys
        .filterNot(usage)
        .map(n => s"$n is not in --help")
    val all = problems ++ undocumented
    if (all.nonEmpty)
      fail(
        s"cli/interface/$program.txt does not match the declared options:\n" +
          all.mkString("  ", "\n  ", "")
      )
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
            case (None, _)                                    => problem(s"rejects ${args.mkString(" ")}")
            case (_, warnings)                                =>
              problem(
                s"does not take ${args.mkString(" ")} ${warnings.mkString(", ")}"
              )
          }
          // Released as a warning for unknown arguments, not an error
          run(name) match {
            case (None, _)                  => ()
            case (Some(_), w) if w.nonEmpty => ()
            case _                          => problem("accepted without a value")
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
