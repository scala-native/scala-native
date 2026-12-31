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

val nativeSuffix = s"native${ScalaNativeCrossVersion.currentBinaryVersion}"

// All test frameworks published for Scala Native 0.5
libraryDependencies ++= {
  val scalaBinary = scalaBinaryVersion.value
  val airspec =
    if (scalaBinary == "3") Seq(("org.wvlet.airframe", "airspec", "2026.2.5"))
    else Nil
  val frameworks = Seq(
    ("org.scalameta", "munit", "1.3.7"),
    ("com.lihaoyi", "utest", "0.9.5"),
    ("org.scalatest", "scalatest", "3.2.20"),
    ("org.scalacheck", "scalacheck", "1.20.0"),
    ("org.typelevel", "weaver-cats", "0.13.2"),
    ("dev.zio", "zio-test-sbt", "2.2.0"),
    ("org.specs2", "specs2-core", "4.23.0"),
    ("qa.hedgehog", "hedgehog-sbt", "0.16.0"),
    ("com.github.scalaprops", "scalaprops", "0.12.1"),
    ("com.eed3si9n.verify", "verify", "1.0.0")
  )
  (frameworks ++ airspec).map {
    case (org, name, version) =>
      org % s"${name}_${nativeSuffix}_$scalaBinary" % version % Test
  }
}

// Frameworks depend on older versions of test-interface, its scheme is strict
libraryDependencySchemes +=
  "org.scala-native" % s"test-interface_${nativeSuffix}_${scalaBinaryVersion.value}" % "always"

testFrameworks := (testFrameworks.value ++ Seq(
  "munit.Framework",
  "utest.runner.Framework",
  "weaver.framework.CatsEffect",
  "zio.test.sbt.ZTestFramework",
  "hedgehog.sbt.Framework",
  "scalaprops.ScalapropsFramework",
  "verify.runner.Framework",
  "wvlet.airspec.Framework"
).map(new TestFramework(_))).distinct

def nativeExecutable(value: Any)(implicit conv: xsbti.FileConverter): File =
  value match {
    case file: File                => file
    case ref: xsbti.VirtualFileRef => conv.toPath(ref).toFile
  }

lazy val checkStandalone = taskKey[Unit](
  "Check that the test binary runs the tests of all frameworks without sbt"
)

checkStandalone := {
  implicit val conv: xsbti.FileConverter = fileConverter.value
  val binary = new TestBinary(nativeExecutable((Test / nativeLink).value))

  val frameworks = Seq(
    "Hedgehog",
    "Scala Native JUnit",
    "ScalaCheck",
    "ScalaTest",
    "Scalaprops",
    "ZIO Test",
    "munit",
    "specs2",
    "utest",
    "verify",
    "weaver-cats-effect"
  ) ++ (if (scalaBinaryVersion.value == "3") Seq("airspec") else Nil)

  // Each framework has 2 classes with 2 tests, JUnit also JUnitFailingTest
  val classes = frameworks.size * 2 + 1
  val list = binary.run()("--list")
  val Listed = """testframeworks\.\w+ \((.+)\)""".r
  val listed = list.out.collect { case Listed(framework) => framework }
  list.check(
    list.exitCode == 0 && list.out.size == classes &&
      listed.distinct.sorted == frameworks.sorted,
    s"should list $classes classes of ${frameworks.mkString(", ")}"
  )

  // In parallel by default
  val tests = frameworks.size * 4 + 1
  for (args <- Seq(Nil, Seq("--jobs=1"))) {
    val all = binary.run()(args: _*)
    all.check(
      all.exitCode == 0 && all.total.contains(
        s"Total: $classes classes, $tests passed, 0 failed, 0 skipped"
      ),
      s"should run all tests with ${args.mkString(" ")}"
    )
    all.check(
      all.out.count(_ == "Custom utest setup") == 1,
      "should use the customized framework"
    )
  }

  // Names of frameworks are not printed if there is only one
  val single = binary.run()("--list", "*.JUnitListTest")
  single.check(
    single.out == Seq("testframeworks.JUnitListTest"),
    "should list a single class"
  )

  val failing = binary.run("FAIL_TEST" -> "1")("*.JUnit*")
  failing.check(
    failing.exitCode == 1 && failing.err.isEmpty &&
      failing.out.contains("Failed testframeworks.JUnitFailingTest") &&
      failing.total
        .contains("Total: 3 classes, 4 passed, 1 failed, 0 skipped"),
    "should report the failure"
  )

  // -z selects ScalaTest tests by a part of the name
  for (flag <- Seq("--test-arg=", "--framework-arg=scalatest=")) {
    val filtered =
      binary.run()("*.ScalaTestListSuite", s"${flag}-z", s"${flag}sum")
    filtered.check(
      filtered.exitCode == 0 && filtered.total
        .contains("Total: 1 classes, 1 passed, 0 failed, 0 skipped"),
      s"$flag should pass arguments to ScalaTest"
    )
  }

  for (args <- Seq(
        Seq("*.ScalaTestListSuite", "--test-arg=--invalid"),
        Seq("--framework-arg=missing=x"),
        Seq("NoSuchTest"),
        Seq("--no-such-option")
      )) {
    val invalid = binary.run()(args: _*)
    invalid.check(
      invalid.exitCode == 2 && invalid.total.isEmpty,
      s"should not run any tests with ${args.mkString(" ")}"
    )
  }
}
