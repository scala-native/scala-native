package remoteargs

import sbt.testing._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}

class RemoteArgsFramework extends Framework {
  def name(): String = "remote-args"

  def fingerprints(): Array[Fingerprint] = Array(RemoteArgsFingerprint)

  def runner(
      args: Array[String],
      remoteArgs: Array[String],
      testClassLoader: ClassLoader
  ): Runner = new RemoteArgsRunner(args, Array("from-controller"))

  def slaveRunner(
      args: Array[String],
      remoteArgs: Array[String],
      testClassLoader: ClassLoader,
      send: String => Unit
  ): Runner = {
    val out = Paths.get(sys.env("WORKER_ARGS_FILE"))
    val content =
      s"args=${args.mkString(",")}\nremoteArgs=${remoteArgs.mkString(",")}\n"
    Files.write(out, content.getBytes(StandardCharsets.UTF_8))
    new RemoteArgsRunner(args, remoteArgs)
  }
}

object RemoteArgsFingerprint extends SubclassFingerprint {
  def isModule(): Boolean = false
  def superclassName(): String = "remoteargs.RemoteArgsSuite"
  def requireNoArgConstructor(): Boolean = true
}

class RemoteArgsRunner(
    runnerArgs: Array[String],
    runnerRemoteArgs: Array[String]
) extends Runner {
  def args: Array[String] = runnerArgs
  def remoteArgs(): Array[String] = runnerRemoteArgs
  def tasks(taskDefs: Array[TaskDef]): Array[Task] =
    taskDefs.map(new RemoteArgsTask(_))
  def done(): String = ""
  def receiveMessage(msg: String): Option[String] = None
  def serializeTask(task: Task, serializer: TaskDef => String): String =
    serializer(task.taskDef())
  def deserializeTask(task: String, deserializer: String => TaskDef): Task =
    new RemoteArgsTask(deserializer(task))
}

class RemoteArgsTask(task: TaskDef) extends Task {
  def taskDef(): TaskDef = task
  def tags(): Array[String] = Array.empty
  def execute(
      eventHandler: EventHandler,
      loggers: Array[Logger]
  ): Array[Task] = Array.empty
  def execute(
      eventHandler: EventHandler,
      loggers: Array[Logger],
      continuation: Array[Task] => Unit
  ): Unit = continuation(execute(eventHandler, loggers))
}
