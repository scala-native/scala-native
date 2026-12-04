package scala.scalanative.testinterface.adapter

// Ported from Scala.js

import sbt.testing._

import scala.collection.concurrent.TrieMap
import scala.concurrent.ExecutionContext

import scala.scalanative.testinterface.adapter.TestAdapter.ManagedRunner
import scala.scalanative.testinterface.common.{
  FrameworkMessage, JVMEndpoints, NativeEndpoints, RunMuxRPC, RunnerArgs
}

private final class RunnerAdapter private (
    runnerArgs: RunnerArgs,
    controller: ManagedRunner,
    testAdapter: TestAdapter
) extends Runner {

  private val runID = runnerArgs.runID
  private val rpcGetter = () => getRunnerRPC()

  private val workers = TrieMap.empty[Long, ManagedRunner]

  // Route master messages to workers, a stopped group worker drops them.
  controller.mux.attach(JVMEndpoints.msgController, runID) { msg =>
    workers
      .get(msg.workerId)
      .foreach(_.mux.send(NativeEndpoints.msgWorker, runID)(msg.msg))
  }

  def args(): Array[String] = runnerArgs.args.toArray

  def remoteArgs(): Array[String] = runnerArgs.remoteArgs.toArray

  def tasks(taskDefs: Array[TaskDef]): Array[Task] =
    testAdapter.groupRunnerOf(taskDefs) match {
      case Some(group) =>
        taskDefs.map { taskDef =>
          group.taskCreated()
          new GroupTask(group, taskDef, task = None)
        }
      case None => createTasks(taskDefs, rpcGetter)
    }

  private def createTasks(
      taskDefs: Array[TaskDef],
      rpcGetter: () => RunMuxRPC
  ): Array[Task] =
    rpcGetter()
      .call(NativeEndpoints.tasks, runID)(taskDefs.toList)
      .await()
      .map(new TaskAdapter(_, runID, rpcGetter))
      .toArray

  /** Created on the group's process when first executed. */
  private final class GroupTask(
      group: TestAdapter#GroupRunner,
      taskDef0: TaskDef,
      task: Option[Task]
  ) extends Task {
    def taskDef(): TaskDef = taskDef0
    def tags(): Array[String] = task.fold(Array.empty[String])(_.tags())

    def execute(handler: EventHandler, loggers: Array[Logger]): Array[Task] =
      group.runTask { mRunner =>
        task
          .fold(createTasks(Array(taskDef0), () => groupRPC(group, mRunner)))(
            Array(_)
          )
          .flatMap(_.execute(handler, loggers))
          .map(t => new GroupTask(group, t.taskDef(), Some(t)))
      }
  }

  private def groupRPC(
      group: TestAdapter#GroupRunner,
      mRunner: ManagedRunner
  ): RunMuxRPC = {
    if (!workers.contains(mRunner.id))
      group.beforeStop(() => finishWorker(mRunner))
    getRunnerRPC(mRunner)
  }

  private def finishWorker(mRunner: ManagedRunner): Unit =
    if (workers.contains(mRunner.id)) {
      try {
        if (!mRunner.com.isClosed)
          mRunner.mux.call(NativeEndpoints.done, runID)(()).await()
      } finally detachWorker(mRunner)
    }

  private def detachWorker(mRunner: ManagedRunner): Unit = {
    workers.remove(mRunner.id)
    mRunner.mux.detach(JVMEndpoints.msgWorker, runID)
  }

  def done(): String = synchronized {
    // .toList to make it strict.
    val workers = this.workers.values.filter(!_.com.isClosed).toList

    try {
      workers
        .map(_.mux.call(NativeEndpoints.done, runID)(()))
        .foreach(_.await())
      // RPC connection was closed, probably due to native runner crash, skip sending fruitless command
      if (controller.com.isClosed) ""
      else controller.mux.call(NativeEndpoints.done, runID)(()).await()
    } finally {
      workers.foreach(detachWorker)
      controller.mux.detach(JVMEndpoints.msgController, runID)

      this.workers.clear()
      testAdapter.runDone(runID)
    }
  }

  private def getRunnerRPC(
      mRunner: ManagedRunner = testAdapter.getRunnerForThread()
  ): RunMuxRPC = mRunner.synchronized {
    if (mRunner != controller && !workers.contains(mRunner.id)) {
      // Put the worker in the map so messages can be routed.
      workers.put(mRunner.id, mRunner)

      // Attach message endpoint.
      mRunner.mux.attach(JVMEndpoints.msgWorker, runID) { msg =>
        controller.mux.send(NativeEndpoints.msgController, runID)(
          new FrameworkMessage(mRunner.id, msg)
        )
      }

      // Start worker.
      mRunner.com.call(NativeEndpoints.createWorker)(runnerArgs).await()
    }

    mRunner.mux
  }
}

private[adapter] object RunnerAdapter {
  def apply(
      testAdapter: TestAdapter,
      frameworkImplName: String,
      args: Array[String],
      remoteArgs: Array[String]
  ): Runner = {
    val runID = testAdapter.runStarting()

    try {
      val runnerArgs =
        new RunnerArgs(runID, frameworkImplName, args.toList, remoteArgs.toList)
      val mRunner = testAdapter.getRunnerForThread()
      val controllerArgs = mRunner.com
        .call(NativeEndpoints.createController)(runnerArgs)
        .await()

      new RunnerAdapter(controllerArgs, mRunner, testAdapter)
    } catch {
      case t: Throwable =>
        testAdapter.runDone(runID)
        throw t
    }
  }
}
