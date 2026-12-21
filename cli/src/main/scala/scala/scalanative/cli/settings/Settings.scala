package scala.scalanative.cli.settings

import scala.collection.mutable
import scala.util.control.NonFatal

/** Outcome of parsing the command line. */
sealed abstract class Parsed[+C]

object Parsed {
  final case class Success[C](value: C) extends Parsed[C]
  final case class Failure(errors: List[String]) extends Parsed[Nothing]

  sealed abstract class Exit extends Parsed[Nothing]
  case object Help extends Exit
  case object Version extends Exit
}

/** Declarative command line settings, in the spirit of the Scala compiler
 *  settings.
 *
 *  Options are matched the same way as by scopt, which the command line
 *  interface was released with. Unknown options are reported as warnings.
 */
final class Settings[C](
    val program: String,
    val version: String,
    val defaults: C,
    val positional: Positional[C],
    val sections: List[Section[C]]
) {
  import Setting._

  val settings: List[Setting[C]] = sections.flatMap(_.settings)

  locally {
    val names = settings.flatMap(_.names)
    val duplicates = names.diff(names.distinct)
    require(
      duplicates.isEmpty,
      s"Duplicate options ${duplicates.mkString(", ")}"
    )
  }

  def header: String = s"$program $version"

  def usage: String = {
    val sb = new StringBuilder
    sb ++= header ++= "\n"
    sb ++= s"Usage: $program [options] [${positional.name}...]\n"
    for (section <- sections) {
      sb ++= "\n" ++= section.title ++= "\n"
      section.settings.foreach { setting =>
        val names = setting.names.reverse.mkString(", ")
        val signature = setting match {
          case v: Value[C] => s"$names ${v.valueName}"
          case _           => names
        }
        val column = 30
        sb ++= "  " ++= signature
        if (signature.length + 2 < column)
          sb ++= " " * (column - signature.length - 2)
        else sb ++= "\n" ++= " " * column
        sb ++= setting.help ++= "\n"
      }
    }
    sb.toString
  }

  def parse(
      args: Seq[String],
      init: C = defaults,
      warn: String => Unit = msg => System.err.println("Warning: " + msg)
  ): Parsed[C] = new Run(args.toIndexedSeq, init, warn).result

  private final class Run(
      args: IndexedSeq[String],
      init: C,
      warn: String => Unit
  ) {
    private var config = init
    private val errors = mutable.ListBuffer.empty[String]
    private val used = mutable.Set.empty[Setting[C]]
    private var exit: Option[Parsed.Exit] = None

    // As scopt, an option given once more than allowed is no longer known
    private def available(s: Setting[C]) = s.repeatable || !used(s)

    private def find(arg: String): Option[(Setting[C], Option[String])] =
      first(settings.iterator.filter(available).flatMap { s =>
        s.names.iterator.collect {
          case name if arg == name         => (s, None)
          case name if isInline(arg, name) =>
            (s, Some(arg.substring(name.length + 1)))
        }
      })

    private def first[T](it: Iterator[T]): Option[T] =
      if (it.hasNext) Some(it.next()) else None

    private def isInline(arg: String, name: String) =
      arg.length > name.length && arg.startsWith(name) && {
        val c = arg.charAt(name.length)
        c == '=' || c == ':'
      }

    private def hasValue(s: Setting[C]) = s.isInstanceOf[Value[_]]

    private def apply(s: Setting[C], arg: String, value: => Option[String]) = {
      used += s
      s match {
        case Flag(_, _, _, update) => config = update(config)
        case Exit(_, _, outcome)   => exit = Some(outcome)
        case v: Value[C]           =>
          value match {
            case None    => warn(s"Missing value after $arg")
            case Some(x) =>
              try v.update(config, x).fold(warn, config = _)
              catch {
                case NonFatal(e) =>
                  errors += s"Option ${v.name} failed when given '$x'. ${e.getMessage}"
              }
          }
      }
    }

    // As scopt, short options can be grouped, as in `-vv`. A value option is
    // matched only in the inline form and given an empty value.
    private def inGroup(s: Setting[C], arg: String): Boolean =
      s.names.exists { name =>
        !name.startsWith("--") &&
        ((arg == name && !hasValue(s)) || isInline(arg, name))
      }

    private def shortOptions(group: String): Unit =
      first(
        (group.length to 1 by -1).iterator
          .map(group.substring(0, _))
          .flatMap { g =>
            settings.iterator
              .filter(s => available(s) && inGroup(s, "-" + g))
              .map((g, _))
          }
      ) match {
        case Some((g, s)) =>
          apply(s, "-" + g, Some(""))
          if (g.length < group.length) shortOptions(group.substring(g.length))
        case None => warn(s"Unknown option -$group")
      }

    def result: Parsed[C] = {
      var i = 0
      var options = true
      while (i < args.length && exit.isEmpty) {
        val arg = args(i)
        // As scopt, every `--` is dropped
        if (arg == "--") options = false
        else if (options && arg.startsWith("-") && arg.length > 1) {
          find(arg) match {
            case Some((s, inline @ Some(_)))    => apply(s, arg, inline)
            case Some((s, None)) if hasValue(s) =>
              val next = if (i + 1 < args.length) Some(args(i + 1)) else None
              apply(s, arg, next)
              if (next.isDefined) i += 1
            case Some((s, None))              => apply(s, arg, None)
            case None if arg.startsWith("--") => warn(s"Unknown option $arg")
            case None                         => shortOptions(arg.substring(1))
          }
        } else config = positional.update(config, arg)
        i += 1
      }
      exit.getOrElse {
        if (errors.nonEmpty) Parsed.Failure(errors.toList)
        else Parsed.Success(config)
      }
    }
  }
}
