package scala.scalanative.testinterface.adapter

// Ported from Scala.js

import sbt.testing.{Framework, TaskDef}

import java.io.File
import java.nio.file.Paths

import scala.annotation.nowarn
import scala.collection.concurrent.TrieMap
import scala.collection.mutable
import scala.concurrent._
import scala.concurrent.duration._

import scala.scalanative.build.Logger
import scala.scalanative.testinterface.NativeRunnerRPC
import scala.scalanative.testinterface.common._

final class TestAdapter(config: TestAdapter.Config) {

  import TestAdapter._

  require(
    config.binaryFile.exists(),
    "Attempted to create a TestAdapter with non existing binary file. "
  )

  /** Map of ThreadId -> ManagedRunner, process group runners use negative ids.
   */
  private val runners = TrieMap.empty[Long, ManagedRunner]

  @volatile private var processGroups = Map.empty[String, ProcessGroup]

  /** State management. May only be accessed under synchronization. */
  private var closed = false
  private var nextRunID = 0
  private var runs = Set.empty[RunMux.RunID]
  private var nextGroupRunnerID = -1L
  private val groupRunners = mutable.Map.empty[ProcessGroup, GroupRunner]

  /** A custom execution context that delegates to the global one for execution,
   *  but handles failures internally.
   */
  private implicit val executionContext: ExecutionContext =
    ExecutionContext.fromExecutor(ExecutionContext.global, reportFailure)

  /** Creates an `sbt.testing.Framework` for each framework that can be found.
   *
   *  The returned Frameworks bind to this TestAdapter and are only valid until
   *  [[close]] is called.
   */
  def loadFrameworks(
      frameworkNames: List[List[String]]
  ): List[Option[Framework]] = {
    getRunnerForThread().com
      .call(NativeEndpoints.detectFrameworks)(frameworkNames)
      .map(_.map(_.map(info => new FrameworkAdapter(info, this))))
      .await()
  }

  /** Tests of each group run in a process of their own, started for the first
   *  task of the group and stopped after its last, like `sbt.Tests.SubProcess`
   *  groups run in a forked JVM.
   */
  def setProcessGroups(groups: Seq[ProcessGroup]): Unit = {
    processGroups = groups.flatMap(g => g.tests.map(_ -> g)).toMap
  }

  /** Releases all resources. All associated runs must be done. */
  def close(): Unit = synchronized {
    val runInfo =
      if (runs.isEmpty) "All runs have completed."
      else s"Incomplete runs: $runs"

    val msg = "TestAdapter.close() was called. " + runInfo

    if (runs.nonEmpty)
      config.logger.warn(msg)

    /* This is the exception callers will see if they are still pending.
     * That's why it is an IllegalStateException.
     */
    val cause = new IllegalStateException(msg)
    stopEverything(cause)
  }

  /** Called when a throwable bubbles up the execution stack.
   *
   *  We terminate everything if this happens to make sure nothing hangs waiting
   *  on an async operation to complete.
   */
  private def reportFailure(cause: Throwable): Unit = {
    val msg = "Fatal failure in tests execution. Aborting all test runs."
    val error = new AssertionError(msg, cause)
    config.logger.error(msg)
    config.logger.trace(error)
    stopEverything(error)
  }

  private def stopEverything(cause: Throwable): Unit = synchronized {
    if (!closed) {
      closed = true
      runners.values.foreach(_.com.close(cause))
      runners.clear()
    }
  }

  private[adapter] def runStarting(): RunMux.RunID = synchronized {
    require(!closed, "We are closed. Cannot create new run.")
    val runID = nextRunID
    nextRunID += 1
    runs += runID
    runID
  }

  /** Called by [[RunnerAdapter]] when the run is completed. */
  private[adapter] def runDone(runID: RunMux.RunID): Unit = synchronized {
    require(runs.contains(runID), s"Tried to remove nonexistent run $runID")
    runs -= runID
  }

  /** The runner of the group all `taskDefs` belong to, if any. */
  private[adapter] def groupRunnerOf(
      taskDefs: Array[TaskDef]
  ): Option[GroupRunner] = {
    val groups = processGroups
    if (groups.isEmpty || taskDefs.isEmpty) None
    else {
      val group = groups.get(taskDefs.head.fullyQualifiedName())
      if (taskDefs.exists(t => groups.get(t.fullyQualifiedName()) != group))
        None
      else
        group.map(group =>
          synchronized(
            groupRunners.getOrElseUpdate(group, new GroupRunner(group))
          )
        )
    }
  }

  /** Runs the tasks of a process group, of all runs, one at a time in a process
   *  started for the first task and stopped after the last one.
   */
  private[adapter] final class GroupRunner(group: ProcessGroup) {
    private var pendingTasks = 0
    private var runner: Option[ManagedRunner] = None
    private var onStop = List.empty[() => Unit]

    def taskCreated(): Unit = synchronized(pendingTasks += 1)

    /** Runs one pending task, the tasks it returns are pending too. */
    def runTask(
        body: ManagedRunner => Array[sbt.testing.Task]
    ): Array[sbt.testing.Task] = synchronized {
      try {
        val tasks = body(runner.getOrElse(start()))
        pendingTasks += tasks.length
        tasks
      } finally {
        pendingTasks -= 1
        if (pendingTasks == 0) stop()
      }
    }

    /** Called before the process is stopped. */
    def beforeStop(action: () => Unit): Unit = synchronized(onStop ::= action)

    private def start(): ManagedRunner = {
      val started = TestAdapter.this.synchronized {
        val runner = startManagedRunner(
          id = nextGroupRunnerID,
          envVars = config.envVars ++ group.envVars,
          workingDirectory = group.workingDirectory
        )
        nextGroupRunnerID -= 1
        runners.put(runner.id, runner)
        runner
      }
      runner = Some(started)
      started
    }

    // Waits for the process to exit, like sbt waits for a forked test JVM.
    private def stop(): Unit = runner.foreach { runner =>
      try onStop.foreach(_())
      finally {
        onStop = Nil
        this.runner = None
        runners.remove(runner.id)
        runner.com.closeAndAwait(
          new IllegalStateException("Test group is done."),
          10.seconds
        )
      }
    }
  }

  private[adapter] def getRunnerForThread(): ManagedRunner = {
    val threadId = Thread.currentThread().getId: @nowarn("cat=deprecation")

    // Note that this is thread safe, since each thread can only operate on
    // the value associated to its thread id.
    runners.getOrElseUpdate(
      threadId,
      startManagedRunner(threadId, config.envVars, workingDirectory = None)
    )
  }

  private def startManagedRunner(
      id: Long,
      envVars: Map[String, String],
      workingDirectory: Option[File]
  ): ManagedRunner = synchronized {
    // Prevent runners from being started after we are closed.
    // Otherwise we might leak runners.
    require(!closed, "We are closed. Cannot create new runner.")

    val com = new NativeRunnerRPC(
      executableFile = config.binaryFile,
      envVars = envVars,
      workingDirectory = workingDirectory,
      args = Seq.empty,
      logger = config.logger
    )
    val mux = new RunMuxRPC(com)

    new ManagedRunner(id, com, mux)
  }
}

object TestAdapter {
  sealed trait Config {
    def binaryFile: File
    def envVars: Map[String, String]
    def logger: Logger

    def withEnvVars(envVars: Map[String, String]): Config
    def withBinaryFile(binaryFile: File): Config
    def withLogger(logger: Logger): Config
  }

  object Config {
    def apply(): Config = ConfigImpl(
      binaryFile = Paths.get("").toFile,
      envVars = Map.empty,
      logger = Logger.default
    )

    private case class ConfigImpl(
        binaryFile: File,
        envVars: Map[String, String],
        logger: Logger
    ) extends Config {
      override def withEnvVars(envVars: Map[String, String]): Config =
        copy(envVars = this.envVars ++ envVars)

      override def withBinaryFile(binaryFile: File): Config =
        copy(binaryFile = binaryFile)

      override def withLogger(logger: Logger): Config = copy(logger = logger)
    }
  }

  /** See [[TestAdapter.setProcessGroups]]. */
  sealed trait ProcessGroup {
    def tests: Set[String]
    def envVars: Map[String, String]
    def workingDirectory: Option[File]

    def withEnvVars(envVars: Map[String, String]): ProcessGroup
    def withWorkingDirectory(workingDirectory: Option[File]): ProcessGroup
  }

  object ProcessGroup {
    def apply(tests: Set[String]): ProcessGroup =
      ProcessGroupImpl(tests, envVars = Map.empty, workingDirectory = None)

    private case class ProcessGroupImpl(
        tests: Set[String],
        envVars: Map[String, String],
        workingDirectory: Option[File]
    ) extends ProcessGroup {
      override def withEnvVars(envVars: Map[String, String]): ProcessGroup =
        copy(envVars = envVars)

      override def withWorkingDirectory(
          workingDirectory: Option[File]
      ): ProcessGroup = copy(workingDirectory = workingDirectory)
    }
  }

  /** The adapter running tests of a framework from
   *  [[TestAdapter.loadFrameworks]].
   */
  def of(framework: Framework): Option[TestAdapter] = framework match {
    case framework: FrameworkAdapter => Some(framework.testAdapter)
    case _                           => None
  }

  private[adapter] final class ManagedRunner(
      val id: Long,
      val com: NativeRunnerRPC,
      val mux: RunMuxRPC
  )
}
