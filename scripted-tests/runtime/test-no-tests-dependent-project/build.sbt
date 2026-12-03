import scala.scalanative.build._

ThisBuild / scalaVersion := {
  val scalaVersion = System.getProperty("scala.version")
  if (scalaVersion == null)
    throw new RuntimeException(
      """|The system property 'scala.version' is not defined.
         |Specify this property using the scriptedLaunchOpts -D.""".stripMargin
    )
  else scalaVersion
}

lazy val core = project
  .enablePlugins(ScalaNativePlugin, ScalaNativeJUnitPlugin)

// No tests and no test framework, optimized like in the original report.
lazy val app = project
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(core)
  .settings(
    nativeConfig ~= { c =>
      val isMac = System.getProperty("os.name").toLowerCase.contains("mac")
      val withLTO =
        if (isMac) c.withLTO(LTO.full)
        else
          c.withLTO(LTO.thin)
            .withLinkingOptions(c.linkingOptions :+ "-fuse-ld=lld")
      withLTO.withMode(Mode.releaseFast)
    },
    // Also exercise the opt-in fatal signal handlers of the test runner.
    Test / envVars += "SCALANATIVE_TEST_DEBUG_SIGNALS" -> "1"
  )

@transient
lazy val checkNoTestProcesses = taskKey[Unit](
  "Check that no test binary of this build is still running"
)

checkNoTestProcesses := {
  val root = (ThisBuild / baseDirectory).value.getCanonicalPath
  def running(): List[ProcessHandle] = {
    val processes = ProcessHandle.allProcesses().iterator()
    var found = List.empty[ProcessHandle]
    while (processes.hasNext) {
      val p = processes.next()
      val cmd = p.info().command()
      if (cmd.isPresent && cmd.get.startsWith(root)) found ::= p
    }
    found
  }
  // Runners are terminated asynchronously after the command completes.
  val deadline = System.nanoTime() + 30L * 1000 * 1000 * 1000
  var leftovers = running()
  while (leftovers.nonEmpty && System.nanoTime() < deadline) {
    Thread.sleep(100)
    leftovers = running()
  }
  leftovers.foreach(_.destroyForcibly())
  assert(leftovers.isEmpty, s"left over processes: ${leftovers.map(_.info())}")
}
