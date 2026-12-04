enablePlugins(ScalaNativePlugin, ScalaNativeJUnitPlugin)

scalaVersion := {
  val scalaVersion = System.getProperty("scala.version")
  if (scalaVersion == null)
    throw new RuntimeException(
      """|The system property 'scala.version' is not defined.
         |Specify this property using the scriptedLaunchOpts -D.""".stripMargin
    )
  else scalaVersion
}

Test / envVars += "RESULTS_DIR" -> (baseDirectory.value / "results").getAbsolutePath

lazy val duplicateTest = settingKey[Boolean]("Put BTest in two test groups")
duplicateTest := false

/* A1Test and A2Test share a process, BTest has one of its own, CTest runs in
 * the default workers. */
Test / testGrouping := {
  val workingDir = baseDirectory.value / "wd-a"
  IO.createDirectory(workingDir)
  val tests = (Test / definedTests).value.map(t => t.name -> t).toMap
  def subProcess(group: String, options: ForkOptions) =
    Tests.SubProcess(options.withEnvVars(Map("GROUP" -> group)))
  Seq(
    Tests.Group(
      "a",
      Seq(tests("test.A1Test"), tests("test.A2Test")),
      subProcess("a", ForkOptions().withWorkingDirectory(workingDir))
    ),
    Tests.Group("b", Seq(tests("test.BTest")), subProcess("b", ForkOptions())),
    Tests.Group(
      "default",
      Seq(tests("test.CTest")) ++
        (if (duplicateTest.value) Seq(tests("test.BTest")) else Nil),
      Tests.InProcess
    )
  )
}

lazy val checkGroups = taskKey[Unit]("Check where each test group ran")

checkGroups := {
  val dir = baseDirectory.value / "results"
  def read(test: String): Map[String, String] =
    IO.readLines(dir / test)
      .map { line =>
        val Array(k, v) = line.split("=", 2)
        k -> v
      }
      .toMap
  val Seq(a1, a2, b, c) = Seq("A1Test", "A2Test", "BTest", "CTest").map(read)
  def check(cond: Boolean, msg: String) = assert(cond, s"$msg: $a1 $a2 $b $c")
  check(a1("pid") == a2("pid"), "group a must run in one process")
  check(
    Set(a1("pid"), b("pid"), c("pid")).size == 3,
    "groups must run in separate processes"
  )
  check(
    a1("group") == "a" && b("group") == "b" && c("group") == "",
    "group env vars"
  )
  check(
    a1("cwd") == (baseDirectory.value / "wd-a").getCanonicalPath,
    "group a working directory"
  )
  check(
    b("cwd") == baseDirectory.value.getCanonicalPath,
    "group b working directory"
  )
  IO.delete(dir)
}

lazy val checkGroupsStopped = taskKey[Unit](
  "Check that a group's process stops once its tests are done"
)

checkGroupsStopped := {
  val dir = baseDirectory.value / "results"
  for (test <- Seq("BTest", "CTest")) {
    val alive = IO.readLines(dir / test).find(_.startsWith("othersAlive="))
    assert(alive == Some("othersAlive="), s"$test: $alive")
  }
  IO.delete(dir)
}

lazy val checkOnlyA1 = taskKey[Unit]("Check that only A1Test ran, in group a")

checkOnlyA1 := {
  val dir = baseDirectory.value / "results"
  val ran = IO.listFiles(dir).map(_.getName).toSet
  assert(ran == Set("A1Test"), s"ran: $ran")
  assert(IO.read(dir / "A1Test").contains("group=a"))
  IO.delete(dir)
}

lazy val checkDuplicateRejected = taskKey[Unit](
  "Check that a test in a Tests.SubProcess group and another group fails"
)

checkDuplicateRejected := {
  val result = (Test / test / testGrouping).result.value
  result.toEither match {
    case Right(_)  => sys.error("duplicate test was not rejected")
    case Left(inc) =>
      val messages = Incomplete.allExceptions(inc).map(_.getMessage)
      assert(
        messages.exists(m =>
          m != null && m.contains("is in more than one group")
        ),
        s"unexpected errors: $messages"
      )
  }
}
