package scala.scalanative.testinterface

import scala.util.Try

/** What the test binary was asked to do by its arguments. */
private[testinterface] sealed trait Command

private[testinterface] object Command {
  case object Help extends Command

  /** Run tests requested by a build tool listening on the port. */
  case class Connect(port: Int) extends Command

  /** Run tests of this binary, without a build tool.
   *
   *  @param jobs
   *    how many test classes can run at the same time
   *  @param frameworkArgs
   *    pairs of a framework name and an argument passed to it, or to all
   *    frameworks if there is no name
   */
  case class Standalone(
      list: Boolean = false,
      logLevel: LogLevel = LogLevel.Info,
      jobs: Int = Runtime.getRuntime().availableProcessors(),
      patterns: List[String] = Nil,
      frameworkArgs: List[(Option[String], String)] = Nil
  ) extends Command

  val usage: String =
    """|Usage: test-main [options] [pattern...]
       |
       |Runs the tests linked into this binary, all of them if no pattern is given.
       |
       |  pattern                         test classes to run, * matches any characters
       |  --list                          print names of the test classes, do not run them
       |  --log-level=<level>             debug, info (default), warn or error
       |  --jobs=<n>                      how many test classes can run at the same time,
       |                                  number of CPUs by default, always 1 if
       |                                  multithreading is disabled
       |  --test-arg=<arg>                pass an argument to all test frameworks,
       |                                  can be used multiple times
       |  --framework-arg=<name>=<arg>    pass an argument to the framework with this
       |                                  name or its part, e.g. munit or weaver,
       |                                  can be used multiple times
       |  --server-port=<port>            run tests requested by a build tool listening on
       |                                  this port, cannot be used with other arguments
       |  --help                          print this message
       |
       |Exit codes: 0 - all tests passed, 1 - some tests failed, 2 - invalid arguments
       |or no tests found
       |""".stripMargin

  def parse(args: List[String]): Either[String, Command] = args match {
    case List(ServerPort(port)) => parsePort(port)
    // Used by test runners which do not know --server-port
    case List(port) if port.matches("[0-9]+") => parsePort(port)
    case _ if args.contains("--help")         => Right(Help)
    case _                                    =>
      args.foldLeft[Either[String, Standalone]](Right(Standalone())) {
        (parsed, arg) => parsed.flatMap(parseArg(_, arg))
      }
  }

  private val ServerPort = new Flag("--server-port")
  private val LogLevelName = new Flag("--log-level")
  private val Jobs = new Flag("--jobs")
  private val TestArg = new Flag("--test-arg")
  private val FrameworkArg = new Flag("--framework-arg")

  private class Flag(name: String) {
    def unapply(arg: String): Option[String] =
      if (arg.startsWith(name + "=")) Some(arg.substring(name.length + 1))
      else None
  }

  private def parsePort(port: String): Either[String, Command] =
    Try(port.toInt).toOption
      .filter(port => port > 0 && port <= 0xffff)
      .map(Connect(_))
      .toRight(s"Invalid server port: $port")

  private def parseArg(
      command: Standalone,
      arg: String
  ): Either[String, Standalone] = arg match {
    case "--list"           => Right(command.copy(list = true))
    case LogLevelName(name) =>
      LogLevel.all
        .find(_.name == name)
        .map(level => command.copy(logLevel = level))
        .toRight {
          val names = LogLevel.all.map(_.name).mkString(", ")
          s"Unknown log level: $name, expected one of: $names"
        }
    case Jobs(value) =>
      Try(value.toInt).toOption
        .filter(_ > 0)
        .map(jobs => command.copy(jobs = jobs))
        .toRight(s"Invalid number of jobs: $value")
    case TestArg(value)      => Right(addFrameworkArg(command, None, value))
    case FrameworkArg(value) =>
      // The argument itself can contain =
      value.split("=", 2) match {
        case Array(name, arg) if name.nonEmpty =>
          Right(addFrameworkArg(command, Some(name), arg))
        case _ => Left(s"Expected --framework-arg=<name>=<arg>, got: $value")
      }
    case ServerPort(_) =>
      Left("--server-port cannot be used with other arguments")
    case _ if arg.startsWith("-") => Left(s"Unknown option: $arg")
    case pattern => Right(command.copy(patterns = command.patterns :+ pattern))
  }

  private def addFrameworkArg(
      command: Standalone,
      framework: Option[String],
      arg: String
  ): Standalone =
    command.copy(frameworkArgs = command.frameworkArgs :+ (framework -> arg))
}
