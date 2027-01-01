package scala.scalanative.testinterface

import sbt.testing._

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.regex.Pattern

import scala.util.control.NonFatal

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.testinterface.TestDiscovery.LinkedFramework

/** Runs the tests linked into this binary, without a build tool. */
private[testinterface] object StandaloneRunner {
  final val Passed = 0
  final val Failed = 1
  final val NotRun = 2

  /** Test classes run by a single framework */
  private case class Suite(framework: LinkedFramework, classes: List[TaskDef])

  private class CannotRun(reason: String) extends RuntimeException(reason)

  /** Returns the exit code */
  def run(command: Command.Standalone): Int =
    try {
      val frameworks = TestDiscovery.frameworks()
      if (frameworks.isEmpty) throw new CannotRun("No test frameworks found")
      val args = resolveArgs(command.frameworkArgs, frameworks)

      val isSelected = matcher(command.patterns)
      val suites = frameworks
        .map { framework =>
          val classes = TestDiscovery
            .testClasses(framework.framework, command.patterns.toSet)
            .filter(test => isSelected(test.fullyQualifiedName()))
          Suite(framework, classes)
        }
        .filter(_.classes.nonEmpty)
      if (suites.isEmpty) throw new CannotRun("No test classes found")

      if (command.list) list(suites)
      else
        runAll(
          suites,
          args,
          command.jobs,
          new ConsoleLogger(command.logLevel)
        )
    } catch {
      case e: CannotRun =>
        System.err.println(e.getMessage())
        NotRun
    }

  private def resolveArgs(
      args: List[(Option[String], String)],
      frameworks: List[LinkedFramework]
  ): List[(LinkedFramework, String)] = args.flatMap {
    case (None, arg)       => frameworks.map(_ -> arg)
    case (Some(name), arg) =>
      TestDiscovery.findFramework(frameworks, name) match {
        case Right(framework) => List(framework -> arg)
        case Left(error)      => throw new CannotRun(error)
      }
  }

  /** As in testOnly, `*` matches any characters */
  private def matcher(patterns: List[String]): String => Boolean = {
    val regexes = patterns.map { pattern =>
      val parts = pattern.split("\\*", -1).map(Pattern.quote(_))
      Pattern.compile(parts.mkString(".*"))
    }
    name => regexes.isEmpty || regexes.exists(_.matcher(name).matches())
  }

  private def list(suites: List[Suite]): Int = {
    for {
      suite <- suites
      name <- suite.classes.map(_.fullyQualifiedName()).distinct
    } println(
      if (suites.size == 1) name else s"$name (${suite.framework.name})"
    )
    Passed
  }

  private def runAll(
      suites: List[Suite],
      frameworkArgs: List[(LinkedFramework, String)],
      jobs: Int,
      logger: ConsoleLogger
  ): Int = {
    // Create all runners first, to not run any tests if arguments are invalid
    val runners = suites.map { suite =>
      val args = frameworkArgs.collect { case (suite.framework, arg) => arg }
      createRunner(suite.framework, args)
    }
    val tasks = suites.zip(runners).flatMap {
      case (suite, runner) => runner.tasks(suite.classes.toArray)
    }
    val events = runClasses(tasks.toArray, jobs, logger)
    // Frameworks can report results until done() returns
    for {
      runner <- runners
      summary <- Option(runner.done()) if summary.nonEmpty
    } logger.print(summary)
    // Frameworks can reject the selected classes
    if (tasks.isEmpty) throw new CannotRun("No tests to run")

    val results = events.map { case (name, events) => name -> count(events) }
    val total = results.map(_._2).foldLeft(Result())(_ + _)
    logger.print(s"Total: ${results.size} classes, $total")
    for ((name, result) <- results if result.failed > 0)
      logger.print(s"Failed $name")
    if (total.failed == 0) Passed else Failed
  }

  private def createRunner(
      framework: LinkedFramework,
      args: List[String]
  ): Runner =
    try
      framework.framework.runner(
        args.toArray,
        Array.empty[String],
        new ScalaNativeClassLoader()
      )
    catch {
      case NonFatal(e) => throw new CannotRun(s"Cannot start $framework: $e")
    }

  /** Results are in the order of tasks */
  private def runClasses(
      tasks: Array[Task],
      jobs: Int,
      logger: ConsoleLogger
  ): List[(String, List[EventCollector])] = {
    val results = new Array[(String, List[EventCollector])](tasks.length)
    val next = new AtomicInteger()

    def runQueued(): Unit = Iterator
      .continually(next.getAndIncrement())
      .takeWhile(_ < tasks.length)
      .foreach(idx => results(idx) = runClass(tasks(idx), logger))

    // The current thread is one of the jobs
    if (LinktimeInfo.isMultithreadingEnabled) {
      val threads = List.tabulate(jobs.min(tasks.length) - 1) { idx =>
        new Thread(() => runQueued(), s"test-runner-${idx + 1}")
      }
      threads.foreach(_.start())
      runQueued()
      threads.foreach(_.join())
    } else runQueued()

    results.toList
  }

  private def runClass(
      task: Task,
      logger: ConsoleLogger
  ): (String, List[EventCollector]) = {
    val name = task.taskDef().fullyQualifiedName()
    // Printed before the tests, to know which class crashed
    logger.debug(s"Started $name")
    val start = System.nanoTime()
    val events = runTask(task, logger)
    val millis = (System.nanoTime() - start) / 1000000
    logger.debug(s"Finished $name: ${count(events)}, $millis ms")
    name -> events
  }

  /** Events of the task and of all its nested tasks */
  private def runTask(
      task: Task,
      logger: ConsoleLogger
  ): List[EventCollector] = {
    val events = new EventCollector
    val nested =
      try task.execute(events, Array(logger)).toList
      catch {
        // Also fatal errors, they would stop only one of the threads
        case e: Throwable =>
          logger.trace(e)
          events.add(Status.Error)
          Nil
      }
    events :: nested.flatMap(runTask(_, logger))
  }

  private def count(events: List[EventCollector]): Result =
    events.map(_.result).foldLeft(Result())(_ + _)

  private case class Result(
      passed: Int = 0,
      failed: Int = 0,
      skipped: Int = 0
  ) {
    def +(other: Result): Result = Result(
      passed + other.passed,
      failed + other.failed,
      skipped + other.skipped
    )
    override def toString: String =
      s"$passed passed, $failed failed, $skipped skipped"
  }

  private class EventCollector extends EventHandler {
    private val statuses = new ConcurrentLinkedQueue[Status]()

    def add(status: Status): Unit = statuses.add(status)
    override def handle(event: Event): Unit = add(event.status())

    def result: Result = {
      val all = statuses.toArray(Array.empty[Status])
      val passed = all.count(_ == Status.Success)
      val failed = all.count(s => s == Status.Failure || s == Status.Error)
      Result(passed, failed, skipped = all.length - passed - failed)
    }
  }
}
