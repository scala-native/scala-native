package scala.scalanative.testinterface.adapter

// Ported from Scala.js

import sbt.testing._

import scala.collection.concurrent.TrieMap
import scala.collection.mutable
import scala.concurrent.ExecutionContext

import scala.scalanative.testinterface.adapter.TestAdapter.{
  ManagedRunner, ProcessGroup
}
import scala.scalanative.testinterface.common.{
  FrameworkMessage, JVMEndpoints, NativeEndpoints, RunMuxRPC, RunnerArgs,
  TaskInfo
}

private final class RunnerAdapter private (
    /* The controller's own args and remoteArgs, passed to workers like sbt
     * passes them to a forked JVM runner. */
    runnerArgs: RunnerArgs,
    controller: ManagedRunner,
    testAdapter: TestAdapter
) extends Runner {

  private val runID = runnerArgs.runID
  private val rpcGetter = () => getRunnerRPC()

  private val workers = TrieMap.empty[Long, ManagedRunner]

  /** Started for the first tasks of a group, stopped after its last task. */
  private val groupWorkers = mutable.Map.empty[ProcessGroup, GroupWorker]

  private final class GroupWorker(val runner: ManagedRunner) {
    var pendingTasks = 0
  }

  // Route master messages to workers, a stopped group worker drops them.
  controller.mux.attach(JVMEndpoints.msgController, runID) { msg =>
    workers
      .get(msg.workerId)
      .foreach(_.mux.send(NativeEndpoints.msgWorker, runID)(msg.msg))
  }

  def args(): Array[String] = runnerArgs.args.toArray

  def remoteArgs(): Array[String] = runnerArgs.remoteArgs.toArray

  def tasks(taskDefs: Array[TaskDef]): Array[Task] =
    testAdapter.processGroupOf(taskDefs) match {
      case Some(group) => groupTasks(group, taskDefs)
      case None        =>
        getRunnerRPC()
          .call(NativeEndpoints.tasks, runID)(taskDefs.toList)
          .await()
          .map(new TaskAdapter(_, runID, rpcGetter, _ => ()))
          .toArray
    }

  private def groupTasks(
      group: ProcessGroup,
      taskDefs: Array[TaskDef]
  ): Array[Task] = {
    val worker = synchronized {
      val worker = groupWorkers.getOrElseUpdate(
        group,
        new GroupWorker(testAdapter.startGroupRunner(group))
      )
      // Keep it running until the tasks are created.
      worker.pendingTasks += 1
      worker
    }
    val rpcGetter = () => getRunnerRPC(worker.runner)
    val executed = (newTasks: Int) =>
      groupTasksExecuted(group, worker, newTasks)
    var tasks = List.empty[TaskInfo]
    try {
      tasks = rpcGetter()
        .call(NativeEndpoints.tasks, runID)(taskDefs.toList)
        .await()
      tasks.map(new TaskAdapter(_, runID, rpcGetter, executed)).toArray
    } finally executed(tasks.size)
  }

  /** Called when a task of `group` is done, after creating `newTasks`. */
  private def groupTasksExecuted(
      group: ProcessGroup,
      worker: GroupWorker,
      newTasks: Int
  ): Unit = {
    val groupDone = synchronized {
      worker.pendingTasks += newTasks - 1
      worker.pendingTasks == 0 && groupWorkers.remove(group).isDefined
    }
    if (groupDone) stopGroupWorker(worker.runner)
  }

  private def stopGroupWorker(mRunner: ManagedRunner): Unit = {
    try {
      if (workers.contains(mRunner.id) && !mRunner.com.isClosed)
        mRunner.mux.call(NativeEndpoints.done, runID)(()).await()
    } finally {
      workers.remove(mRunner.id)
      mRunner.mux.detach(JVMEndpoints.msgWorker, runID)
      testAdapter.stopGroupRunner(mRunner)
    }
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
      workers.foreach(_.mux.detach(JVMEndpoints.msgWorker, runID))
      controller.mux.detach(JVMEndpoints.msgController, runID)

      // Groups with tasks that never ran.
      groupWorkers.values.foreach(w => testAdapter.stopGroupRunner(w.runner))
      groupWorkers.clear()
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
