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

import UncachedCompat._

lazy val forkGroups = settingKey[Boolean]("Use Tests.SubProcess test groups")
forkGroups := true

Test / testGrouping := Def.uncached {
  val policy =
    if (forkGroups.value) Tests.SubProcess(ForkOptions()) else Tests.InProcess
  (Test / definedTests).value.map { test =>
    Tests.Group(test.name, Seq(test), policy)
  }
}

@transient
lazy val checkSubProcessRejected = taskKey[Unit](
  "Check that Tests.SubProcess test groups fail with a clear error"
)

checkSubProcessRejected := {
  val result = (Test / test / testGrouping).result.value
  result.toEither match {
    case Right(_)  => sys.error("Tests.SubProcess group was not rejected")
    case Left(inc) =>
      val messages = Incomplete.allExceptions(inc).map(_.getMessage)
      val expected = "uses Tests.SubProcess"
      assert(
        messages.exists(m => m != null && m.contains(expected)),
        s"unexpected errors: $messages"
      )
  }
}
