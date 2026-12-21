package scala.scalanative.cli.settings

import scala.collection.mutable
import scala.util.control.NonFatal

/** A command line option updating the parsed value of type `C`. */
sealed abstract class Setting[C] {

  /** Names accepted on the command line, the primary one first. */
  def names: List[String]
  def help: String

  /** Can be given more than once. */
  def repeatable: Boolean

  def name: String = names.head
}

object Setting {

  /** Takes no value, like `--check`. */
  final case class Flag[C](
      names: List[String],
      help: String,
      repeatable: Boolean,
      update: C => C
  ) extends Setting[C]

  /** Takes a value, as `--gc immix`, `--gc=immix` or `--gc:immix`. */
  final case class Value[C](
      names: List[String],
      valueName: String,
      help: String,
      repeatable: Boolean,
      update: (String, C) => C
  ) extends Setting[C]

  /** Ends parsing with the given outcome, like `--help`. */
  final case class Exit[C](
      names: List[String],
      help: String,
      outcome: Parsed.Exit
  ) extends Setting[C] {
    def repeatable: Boolean = true
  }
}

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
final class Settings[C](val program: String, val version: String) {
  import Setting._

  private val entries = mutable.ListBuffer.empty[Either[String, Setting[C]]]
  private var positionalName = "args"
  private var positionalUpdate: (String, C) => C = (_, c) => c
  private val currentWarn =
    new scala.util.DynamicVariable[String => Unit](msg =>
      System.err.println("Warning: " + msg)
    )

  def settings: List[Setting[C]] = entries.collect { case Right(s) => s }.toList

  /** Starts a section of the usage text. */
  def section(title: String): Unit = entries += Left(title)

  def flag(names: String*)(help: String, repeatable: Boolean = false)(
      update: C => C
  ): Unit = add(Flag(names.toList, help, repeatable, update))

  def value[T](names: String*)(
      valueName: String,
      help: String,
      repeatable: Boolean = false
  )(update: (T, C) => C)(implicit read: Read[T]): Unit =
    add(
      Value[C](
        names.toList,
        valueName,
        help,
        repeatable,
        (v, c) => update(read(v), c)
      )
    )

  def help(names: String*)(help: String): Unit =
    add(Exit(names.toList, help, Parsed.Help))

  def version(names: String*)(help: String): Unit =
    add(Exit(names.toList, help, Parsed.Version))

  /** Arguments not starting with a dash. */
  def positional(name: String)(update: (String, C) => C): Unit = {
    positionalName = name
    positionalUpdate = update
  }

  /** Reports a warning from an update function. */
  def warn(msg: String): Unit = currentWarn.value(msg)

  private def add(setting: Setting[C]): Unit = {
    val taken = settings.flatMap(_.names).toSet
    setting.names.foreach { name =>
      require(!taken(name), s"Duplicate option $name")
    }
    entries += Right(setting)
  }

  def header: String = s"$program $version"

  def usage: String = {
    val sb = new StringBuilder
    sb ++= header ++= "\n"
    sb ++= s"Usage: $program [options] [$positionalName...]\n"
    entries.foreach {
      case Left(title)    => sb ++= "\n" ++= title ++= "\n"
      case Right(setting) =>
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
    sb.toString
  }

  def parse(
      args: Seq[String],
      init: C,
      warn: String => Unit = currentWarn.value
  ): Parsed[C] =
    currentWarn.withValue(warn)(new Run(args.toIndexedSeq, init, warn).result)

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
              try config = v.update(x, config)
              catch {
                case NonFatal(e) =>
                  errors += s"Option ${v.name} failed when given '$x'. ${e.getMessage}"
              }
          }
      }
    }

    // Options without a value can be grouped, as in `-vv`
    private def shortOptions(group: String): Unit =
      first(
        (group.length to 1 by -1).iterator
          .map(group.substring(0, _))
          .flatMap { g =>
            find("-" + g).collect { case (s, None) if !hasValue(s) => (g, s) }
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
        if (options && arg == "--") options = false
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
        } else config = positionalUpdate(arg, config)
        i += 1
      }
      exit.getOrElse {
        if (errors.nonEmpty) Parsed.Failure(errors.toList)
        else Parsed.Success(config)
      }
    }
  }
}
