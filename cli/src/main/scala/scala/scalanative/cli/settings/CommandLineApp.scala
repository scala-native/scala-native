package scala.scalanative.cli.settings

/** Entry point parsing its arguments into `C` with declared settings.
 *
 *  Only `main` exits the process, `run` returns the exit code.
 */
abstract class CommandLineApp[C](program: String, version: String) {

  /** Value of the settings when no option is given. */
  protected def defaults: C

  /** Declares the settings of the program. */
  protected def declare(settings: Settings[C]): Unit

  /** Runs the program with parsed settings, returns the exit code. */
  def run(options: C): Int

  lazy val settings: Settings[C] = {
    val s = new Settings[C](program, version)
    declare(s)
    s
  }

  final def main(args: Array[String]): Unit = sys.exit(run(args))

  final def run(args: Array[String]): Int =
    settings.parse(args.toSeq, defaults) match {
      case Parsed.Success(options) => run(options)
      case Parsed.Help             => println(settings.usage); 0
      case Parsed.Version          => println(settings.header); 0
      case Parsed.Failure(errors)  =>
        errors.foreach(e => System.err.println("Error: " + e))
        System.err.println("Try --help for more information.")
        1
    }

  /** Parses `args`, `None` if they are invalid or ask to exit. */
  def parse(
      args: Seq[String],
      warn: String => Unit = msg => System.err.println("Warning: " + msg)
  ): Option[C] =
    settings.parse(args, defaults, warn) match {
      case Parsed.Success(options) => Some(options)
      case Parsed.Failure(errors)  =>
        errors.foreach(e => System.err.println("Error: " + e))
        None
      case _: Parsed.Exit => None
    }
}
