package scala.scalanative.cli.settings

/** A command line option updating the parsed value of type `C`. */
sealed abstract class Setting[C] {

  /** Names accepted on the command line, the primary one first. */
  def names: List[String]
  def help: String

  /** Can be given more than once. */
  def repeatable: Boolean

  def name: String = names.head

  /** The same option updating a part of a larger value `P`. */
  def lift[P](get: P => C, set: (P, C) => P): Setting[P]
}

object Setting {

  /** Takes no value, like `--check`. */
  final case class Flag[C](
      names: List[String],
      help: String,
      repeatable: Boolean,
      update: C => C
  ) extends Setting[C] {
    def lift[P](get: P => C, set: (P, C) => P): Setting[P] =
      copy(update = (p: P) => set(p, update(get(p))))
  }

  /** Takes a value, as `--gc immix`, `--gc=immix` or `--gc:immix`.
   *
   *  `update` throws on an invalid value, `Left` ignores it with a warning.
   */
  final case class Value[C](
      names: List[String],
      valueName: String,
      help: String,
      repeatable: Boolean,
      update: (C, String) => Either[String, C]
  ) extends Setting[C] {
    def lift[P](get: P => C, set: (P, C) => P): Setting[P] =
      copy(update = (p: P, v: String) => update(get(p), v).map(set(p, _)))
  }

  /** Ends parsing with the given outcome, like `--help`. */
  final case class Exit[C](
      names: List[String],
      help: String,
      outcome: Parsed.Exit
  ) extends Setting[C] {
    def repeatable: Boolean = true
    def lift[P](get: P => C, set: (P, C) => P): Setting[P] =
      Exit(names, help, outcome)
  }
}

/** Arguments not starting with a dash. */
final case class Positional[C](name: String, update: (C, String) => C)

/** A titled section of the usage text. */
final case class Section[C](title: String, settings: List[Setting[C]]) {
  def lift[P](get: P => C)(set: (P, C) => P): Section[P] =
    Section(title, settings.map(_.lift(get, set)))
}

/** Options of a usage section, declared as members of an object:
 *
 *  {{{
 *  object ConfigOptions extends Options[ConfigOptions]("Config options:") {
 *    val main = value[String]("--main")("<main>", "Main class")(
 *      (c, x) => c.copy(main = Some(x))
 *    )
 *  }
 *  }}}
 *
 *  Options are listed in the order of declaration. `Read` instances used by
 *  them have to be defined before.
 */
abstract class Options[C](val title: String) {
  private val declared = scala.collection.mutable.ListBuffer.empty[Setting[C]]

  def settings: List[Setting[C]] = declared.toList

  def section: Section[C] = Section(title, settings)

  def lift[P](get: P => C)(set: (P, C) => P): Section[P] =
    section.lift(get)(set)

  private def declare(setting: Setting[C]): Setting[C] = {
    declared += setting
    setting
  }

  protected def flag(names: String*)(help: String, repeatable: Boolean = false)(
      update: C => C
  ): Setting[C] = declare(Setting.Flag(names.toList, help, repeatable, update))

  protected def value[T](names: String*)(
      valueName: String,
      help: String,
      repeatable: Boolean = false
  )(update: (C, T) => C)(implicit read: Read[T]): Setting[C] =
    validated[T](names: _*)(valueName, help, repeatable)((c, x) =>
      Right(update(c, x))
    )

  /** A value that is ignored with a warning when `update` returns `Left`. */
  protected def validated[T](names: String*)(
      valueName: String,
      help: String,
      repeatable: Boolean = false
  )(update: (C, T) => Either[String, C])(implicit read: Read[T]): Setting[C] =
    declare(
      Setting.Value[C](
        names.toList,
        valueName,
        help,
        repeatable,
        (c, v) => update(c, read(v))
      )
    )

  protected def help(names: String*)(help: String): Setting[C] =
    declare(Setting.Exit(names.toList, help, Parsed.Help))

  protected def version(names: String*)(help: String): Setting[C] =
    declare(Setting.Exit(names.toList, help, Parsed.Version))
}

/** `--help` and `--version`. */
final class HelpOptions[C] extends Options[C]("Help options:") {
  val printHelp = help("--help", "-h")("Print this usage text and exit.")

  val printVersion =
    version("--version")("Print scala-native-cli version and exit.")
}
