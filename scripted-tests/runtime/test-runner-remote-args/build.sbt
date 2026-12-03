enablePlugins(ScalaNativePlugin)

scalaVersion := {
  val scalaVersion = System.getProperty("scala.version")
  if (scalaVersion == null)
    throw new RuntimeException(
      """|The system property 'scala.version' is not defined.
         |Specify this property using the scriptedLaunchOpts -D.""".stripMargin
    )
  else scalaVersion
}

val remoteArgsFramework = new TestFramework("remoteargs.RemoteArgsFramework")

testFrameworks += remoteArgsFramework

lazy val workerArgsFile = settingKey[File]("File written by the worker runner")
workerArgsFile := target.value / "worker-args.txt"

Test / envVars += "WORKER_ARGS_FILE" -> workerArgsFile.value.getAbsolutePath

@transient
lazy val checkRemoteArgs = taskKey[Unit](
  "Check that the controller's remoteArgs reach the worker runner"
)

checkRemoteArgs := {
  val out = workerArgsFile.value
  IO.delete(out)
  val framework = (Test / loadedTestFrameworks).value(remoteArgsFramework)
  val runner = framework.runner(Array("a", "b"), Array.empty, null)
  assert(
    runner.remoteArgs().toList == List("from-controller"),
    s"controller remoteArgs: ${runner.remoteArgs().toList}"
  )
  val taskDef = new sbt.testing.TaskDef(
    "remoteargs.Dummy",
    framework.fingerprints().head,
    false,
    Array.empty
  )
  // A worker runner is created for each thread other than the controller's.
  var failure: Option[Throwable] = None
  val worker = new Thread(new Runnable {
    def run(): Unit =
      try runner.tasks(Array(taskDef))
      catch { case t: Throwable => failure = Some(t) }
  })
  worker.start()
  worker.join()
  runner.done()
  failure.foreach(throw _)
  val content = IO.read(out)
  val expected = "args=a,b\nremoteArgs=from-controller\n"
  assert(content == expected, s"worker received:\n$content")
}
