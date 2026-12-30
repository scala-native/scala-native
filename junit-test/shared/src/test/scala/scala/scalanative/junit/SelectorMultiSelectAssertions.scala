package scala.scalanative.junit

import sbt.testing._

import scala.collection.mutable.ListBuffer
import scala.concurrent.ExecutionContext.Implicits.global
import scala.reflect.NameTransformer

import org.junit.Assert._
import org.junit._

import scala.scalanative.junit.async._
import scala.scalanative.junit.utils.JUnitTestPlatformImpl

object SelectorMultiSelectSample {
  val lifecycle: ListBuffer[String] = ListBuffer.empty[String]

  @BeforeClass def beforeClass(): Unit = {
    lifecycle += "beforeClass"
  }

  @AfterClass def afterClass(): Unit = {
    lifecycle += "afterClass"
  }
}

class SelectorMultiSelectSample {
  @Test def alpha(): Unit = {
    SelectorMultiSelectSample.lifecycle += "alpha"
  }

  @Test def beta(): Unit = {
    SelectorMultiSelectSample.lifecycle += "beta"
  }

  @Ignore @Test def gammaIgnored(): Unit = {
    SelectorMultiSelectSample.lifecycle += "gammaIgnored"
  }

  @Test def delta(): Unit = {
    SelectorMultiSelectSample.lifecycle += "delta"
  }

  @Test def `op+*`(): Unit = {
    SelectorMultiSelectSample.lifecycle += "op+*"
  }
}

class `SelectorMultiSelectSample_+` {
  @Test def plain(): Unit = ()
  @Test def `op+`(): Unit = ()
  @Test def `op-`(): Unit = ()
  // Not the encoded form of op+, but it has the same decoded form
  @Test def op$u002B(): Unit = ()
}

class SelectorMultiSelectDotsSample {
  @Test def alpha(): Unit = ()
  // The qualified name of alpha matches this name if it is taken as a regex
  @Test def scala_scalanative_junit_SelectorMultiSelectDotsSample_alpha()
      : Unit = ()
}

object SelectorMultiSelectIgnoredSample {
  @BeforeClass def beforeClass(): Unit = {
    SelectorMultiSelectSample.lifecycle += "beforeClass"
  }

  @AfterClass def afterClass(): Unit = {
    SelectorMultiSelectSample.lifecycle += "afterClass"
  }
}

@Ignore class SelectorMultiSelectIgnoredSample {
  @Test def alpha(): Unit = {
    SelectorMultiSelectSample.lifecycle += "alpha"
  }
}

object SelectorMultiSelectIgnoredTestsSample {
  @BeforeClass def beforeClass(): Unit = {
    SelectorMultiSelectSample.lifecycle += "beforeClass"
  }

  @AfterClass def afterClass(): Unit = {
    SelectorMultiSelectSample.lifecycle += "afterClass"
  }
}

class SelectorMultiSelectIgnoredTestsSample {
  @Ignore @Test def alpha(): Unit = ()
  @Ignore @Test def beta(): Unit = ()
}

class SelectorMultiSelectAssertions {
  private val sampleFqcn = classOf[SelectorMultiSelectSample].getName

  private case class RunOutcome(
      events: List[(Status, String)],
      logs: List[String],
      lifecycle: List[String]
  )

  private def createRunner(args: List[String]): Runner =
    new com.novocode.junit.JUnitFramework().runner(
      args.toArray,
      Array.empty,
      JUnitTestPlatformImpl.getClassLoader
    )

  private def runSample(
      args: List[String],
      selectors: Array[Selector],
      className: String = sampleFqcn
  ): RunOutcome = {
    SelectorMultiSelectSample.lifecycle.clear()
    val events = ListBuffer.empty[(Status, String)]
    val logs = ListBuffer.empty[String]

    val recorder = new Logger with EventHandler {
      def ansiCodesSupported(): Boolean = false
      def info(msg: String): Unit = { logs += msg; () }
      def warn(msg: String): Unit = { logs += msg; () }
      def debug(msg: String): Unit = { logs += msg; () }
      def error(msg: String): Unit = { logs += msg; () }
      def trace(t: Throwable): Unit = throw t
      def handle(event: Event): Unit = {
        val selName = event.selector() match {
          case ts: TestSelector => ts.testName()
          case other            => other.toString
        }
        events += ((event.status(), selName))
      }
    }

    val framework = new com.novocode.junit.JUnitFramework()
    val junitFp = framework
      .fingerprints()
      .collectFirst {
        case af: AnnotatedFingerprint
            if af.annotationName() == "org.junit.Test" =>
          af
      }
      .getOrElse(framework.fingerprints().head)

    val runner = createRunner(args)
    val tasks = runner.tasks(
      Array(new TaskDef(className, junitFp, true, selectors))
    )

    await(
      JUnitTestPlatformImpl.executeLoop(tasks, recorder).map { _ =>
        runner.done()
      }
    )

    RunOutcome(
      events = events.toList,
      logs = logs.toList,
      lifecycle = SelectorMultiSelectSample.lifecycle.toList
    )
  }

  @Test def multipleTestSelectorsRunOnlySelectedMethods(): Unit = {
    val res = runSample(
      List("-v", "-n"),
      Array(new TestSelector("alpha"), new TestSelector("delta"))
    )
    val succeeded = res.events.collect { case (Status.Success, n) => n }.toSet
    val ignored = res.events.collect { case (Status.Ignored, n) => n }.toSet

    assertEquals(
      Set(s"$sampleFqcn.alpha", s"$sampleFqcn.delta"),
      succeeded
    )
    assertEquals(
      Set(
        s"$sampleFqcn.beta",
        s"$sampleFqcn.gammaIgnored",
        s"$sampleFqcn.op$$plus$$times"
      ),
      ignored
    )
    assertEquals(
      List("beforeClass", "alpha", "delta", "afterClass"),
      res.lifecycle.take(1) ++
        res.lifecycle.slice(1, res.lifecycle.size - 1).sorted ++
        res.lifecycle.takeRight(1)
    )
    assertTrue(
      res.logs.exists(_.contains("0 failed, 0 ignored, 2 total"))
    )
  }

  @Test def cliTestsOptionSupportsCommaAndRegexMultiSelect(): Unit = {
    val res = runSample(
      List("-v", "-n", "--tests=al.*,delta"),
      Array(new SuiteSelector())
    )
    val succeeded = res.events.collect { case (Status.Success, n) => n }.toSet
    val ignored = res.events.collect { case (Status.Ignored, n) => n }.toSet

    assertEquals(
      Set(s"$sampleFqcn.alpha", s"$sampleFqcn.delta"),
      succeeded
    )
    assertEquals(
      Set(
        s"$sampleFqcn.beta",
        s"$sampleFqcn.gammaIgnored",
        s"$sampleFqcn.op$$plus$$times"
      ),
      ignored
    )
    assertTrue(
      res.logs.exists(_.contains("0 failed, 0 ignored, 2 total"))
    )
  }

  @Test def cliGlobPatternsSupportMultiSelectWithoutIgnoredNoise(): Unit = {
    val res = runSample(
      List("-v", "-n", "*alpha", "*delta"),
      Array(new SuiteSelector())
    )
    val succeeded = res.events.collect { case (Status.Success, n) => n }.toSet
    val ignored = res.events.collect { case (Status.Ignored, n) => n }

    assertEquals(
      Set(s"$sampleFqcn.alpha", s"$sampleFqcn.delta"),
      succeeded
    )
    assertTrue(s"unexpected ignored events: $ignored", ignored.isEmpty)
    assertTrue(
      res.logs.exists(_.contains("0 failed, 0 ignored, 2 total"))
    )
  }

  @Test def zeroMatchesSkipBeforeAndAfterClass(): Unit = {
    val bySelector = runSample(
      List("-v", "-n"),
      Array(new TestSelector("doesNotExist"))
    )
    assertTrue(bySelector.lifecycle.isEmpty)
    assertEquals(
      List("alpha", "beta", "delta", "gammaIgnored", "op$plus$times").map {
        name => (Status.Ignored, s"$sampleFqcn.$name")
      },
      bySelector.events.sortBy(_._2)
    )
    assertTrue(
      bySelector.logs.exists(_.contains("0 failed, 0 ignored, 0 total"))
    )

    val byGlob = runSample(
      List("-v", "-n", "*doesNotExist"),
      Array(new SuiteSelector())
    )
    assertTrue(byGlob.lifecycle.isEmpty)
    assertTrue(byGlob.events.isEmpty)
    assertTrue(
      byGlob.logs.exists(_.contains("0 failed, 0 ignored, 0 total"))
    )
  }

  @Test def globMatchesIgnoredClassByItsNameOnly(): Unit = {
    val className = classOf[SelectorMultiSelectIgnoredSample].getName

    for (glob <- List("*doesNotExist", "*alpha")) {
      val res =
        runSample(List("-v", "-n", glob), Array(new SuiteSelector()), className)
      assertEquals(glob, Nil, res.events)
      assertEquals(glob, Nil, res.lifecycle)
      assertTrue(
        glob,
        res.logs.exists(_.contains("0 failed, 0 ignored, 0 total"))
      )
    }

    // Other than a glob, --tests= does not hide an ignored class
    for (arg <- List("*IgnoredSample", "--tests=doesNotExist")) {
      val res =
        runSample(List("-v", "-n", arg), Array(new SuiteSelector()), className)
      assertEquals(arg, List((Status.Ignored, className)), res.events)
      assertEquals(arg, Nil, res.lifecycle)
      assertTrue(
        arg,
        res.logs.exists(_.contains("0 failed, 1 ignored, 0 total"))
      )
    }
  }

  @Test def ignoredClassDoesNotRunBeforeAndAfterClass(): Unit = {
    val className = classOf[SelectorMultiSelectIgnoredSample].getName
    val selectors =
      List(
        new SuiteSelector(),
        new TestSelector("alpha"),
        new TestSelector("x")
      )
    for (selector <- selectors) {
      val res = runSample(List("-v", "-n"), Array(selector), className)
      assertEquals(
        selector.toString,
        List((Status.Ignored, className)),
        res.events
      )
      assertEquals(selector.toString, Nil, res.lifecycle)
      assertTrue(
        selector.toString,
        res.logs.exists(_.contains("0 failed, 1 ignored, 0 total"))
      )
    }
  }

  @Test def onlyIgnoredTestsDoNotRunBeforeAndAfterClass(): Unit = {
    val className = classOf[SelectorMultiSelectIgnoredTestsSample].getName
    val all =
      runSample(List("-v", "-n"), Array(new SuiteSelector()), className)
    assertEquals(
      List("alpha", "beta").map(n => (Status.Ignored, s"$className.$n")),
      all.events.sortBy(_._2)
    )
    assertEquals(Nil, all.lifecycle)
    assertTrue(all.logs.exists(_.contains("0 failed, 2 ignored, 0 total")))

    // The other tests of the class would run, but they are not selected
    val runs = List(
      runSample(List("-v", "-n"), Array(new TestSelector("gammaIgnored"))),
      runSample(
        List("-v", "-n", "--tests=gammaIgnored"),
        Array(new SuiteSelector())
      ),
      runSample(List("-v", "-n", "*.gammaIgnored"), Array(new SuiteSelector()))
    )
    for (res <- runs) {
      assertTrue(
        res.events.contains((Status.Ignored, s"$sampleFqcn.gammaIgnored"))
      )
      assertEquals(Nil, res.lifecycle)
      assertTrue(res.logs.exists(_.contains("0 failed, 1 ignored, 0 total")))
    }
  }

  @Test def cliTestsOptionAddsToTheTestSelectors(): Unit = {
    def succeeded(args: String*)(selectors: Selector*): Set[String] =
      runSample(List("-v", "-n") ++ args, selectors.toArray).events.collect {
        case (Status.Success, n) => n.stripPrefix(s"$sampleFqcn.")
      }.toSet

    val alpha = new TestSelector("alpha")
    assertEquals(Set("alpha", "delta"), succeeded("--tests=del.*")(alpha))
    assertEquals(Set("alpha"), succeeded("--tests=,")(alpha))
    // A glob limits both, and the whole class is no single test
    assertEquals(Set("delta"), succeeded("*.delta", "--tests=del.*")(alpha))
    assertEquals(
      Set("delta"),
      succeeded("--tests=del.*")(new SuiteSelector(), alpha)
    )
  }

  @Test def testWildcardSelectorHasToReachTheMethodName(): Unit = {
    // JUnit on JVM ignores a TestWildcardSelector
    if (!JUnitTestPlatformImpl.isJVM) {
      def succeeded(wildcard: String): Set[String] =
        runSample(
          List("-v", "-n"),
          Array(new TestWildcardSelector(wildcard))
        ).events.collect {
          case (Status.Success, n) => n.stripPrefix(s"$sampleFqcn.")
        }.toSet

      assertEquals(Set("alpha"), succeeded("lph"))
      assertEquals(Set("alpha"), succeeded("Sample.al"))
      assertEquals(Set("alpha"), succeeded(s"$sampleFqcn.alpha"))
      assertEquals(Set("op$plus$times"), succeeded("+"))
      assertEquals(Set.empty[String], succeeded("MultiSelect"))
      assertEquals(Set.empty[String], succeeded("Sample."))
      assertEquals(Set.empty[String], succeeded(sampleFqcn + ".alphabet"))
    }
  }

  @Test def testSelectorSupportsRegex(): Unit = {
    def succeeded(names: String*): Set[String] =
      runSample(
        List("-v", "-n"),
        names.map(new TestSelector(_): Selector).toArray
      ).events.collect { case (Status.Success, n) => n }.toSet

    assertEquals(Set(s"$sampleFqcn.alpha"), succeeded("al.*"))
    assertEquals(
      Set(s"$sampleFqcn.alpha", s"$sampleFqcn.beta", s"$sampleFqcn.delta"),
      succeeded("alpha|beta", "del.a")
    )
    // The whole name has to match
    assertEquals(Set.empty[String], succeeded("lph"))

    // JUnit on JVM has no literal match, and fails for an invalid regex
    if (!JUnitTestPlatformImpl.isJVM) {
      assertEquals(Set(s"$sampleFqcn.op$$plus$$times"), succeeded("op+*"))
      assertEquals(
        Set(s"$sampleFqcn.op$$plus$$times"),
        succeeded("op$plus$times")
      )
      assertEquals(Set(s"$sampleFqcn.alpha"), succeeded("[", "al.*"))
    }
  }

  @Test def cliTestsOptionWithoutAnyNameSelectsNoTest(): Unit = {
    val res = runSample(
      List("-v", "-n", "--tests=,"),
      Array(new SuiteSelector())
    )
    assertTrue(res.lifecycle.isEmpty)
    assertEquals(
      List("alpha", "beta", "delta", "gammaIgnored", "op$plus$times").map {
        name => (Status.Ignored, s"$sampleFqcn.$name")
      },
      res.events.sortBy(_._2)
    )
    assertTrue(
      res.logs.exists(_.contains("0 failed, 0 ignored, 0 total"))
    )
  }

  @Test def nativeEnhancedWildcardAndSymbolicTestSelectors(): Unit = {
    if (!JUnitTestPlatformImpl.isJVM) {
      val byWildcardAndDecoded = runSample(
        List("-v", "-n", "-s"),
        Array(
          new TestWildcardSelector("alp"),
          new TestSelector("op+*"),
          new TestSelector(s"$sampleFqcn.delta")
        )
      )
      val succeeded =
        byWildcardAndDecoded.events.collect {
          case (Status.Success, n) => n
        }.toSet
      assertEquals(
        Set(
          s"$sampleFqcn.alpha",
          s"$sampleFqcn.op+*",
          s"$sampleFqcn.delta"
        ),
        succeeded
      )
    }
  }

  @Test def reportedNamesSelectTheReportedTest(): Unit = {
    // JUnit on JVM does not select tests by the names that it reports
    if (!JUnitTestPlatformImpl.isJVM) {
      val className = classOf[`SelectorMultiSelectSample_+`].getName
      val argss = List(List("-v", "-n"), List("-v", "-n", "-s"))
      for (firstArgs <- argss; secondArgs <- argss) {
        val first =
          runSample(firstArgs, Array(new SuiteSelector()), className)
        assertEquals(4, first.events.size)
        first.events.foreach {
          case (status, name) =>
            assertEquals(Status.Success, status)
            val second =
              runSample(secondArgs, Array(new TestSelector(name)), className)
            // The names have another form if only one of the runs has -s
            def comparable(names: List[String]): List[String] =
              if (firstArgs == secondArgs) names
              else names.map(NameTransformer.decode)
            assertEquals(
              s"$name, $firstArgs, $secondArgs",
              comparable(first.events.map(_._2).filter(_ == name)),
              comparable(
                second.events.collect { case (Status.Success, n) => n }
              )
            )
        }
      }
    }
  }

  @Test def reportedNamesAreNotTakenAsRegex(): Unit = {
    // JUnit on JVM takes each name as a regex
    if (!JUnitTestPlatformImpl.isJVM) {
      val className = classOf[SelectorMultiSelectDotsSample].getName
      def succeeded(names: String*): List[String] =
        runSample(
          List("-v", "-n"),
          names.map(new TestSelector(_): Selector).toArray,
          className
        ).events.collect { case (Status.Success, n) => n }.sorted

      val alpha = s"$className.alpha"
      val other = s"$className.${className.replace('.', '_')}_alpha"
      assertEquals(List(alpha), succeeded(alpha))
      assertEquals(List(other), succeeded(other))
      // Other names are still taken as a regex
      assertEquals(List(alpha, other), succeeded(alpha, "scala_.*"))
      assertEquals(List(alpha, other), succeeded(".*alpha"))
    }
  }

  @Test def invalidTestsRegexIsRejectedByTheRunner(): Unit = {
    // JUnit on JVM reports an error for each class instead
    if (!JUnitTestPlatformImpl.isJVM) {
      val e = assertThrows(
        classOf[IllegalArgumentException],
        () => createRunner(List("-v", "-n", "--tests=alpha,["))
      )
      assertTrue(e.getMessage, e.getMessage.startsWith("--tests=[: "))
    }
  }

  @Test def classLevelFailureSelectsTheWholeClass(): Unit = {
    if (!JUnitTestPlatformImpl.isJVM) {
      val className = classOf[ExceptionBeforeClass].getName
      val first =
        runSample(List("-v", "-n"), Array(new SuiteSelector()), className)
      assertEquals(List((Status.Failure, className)), first.events)

      val second = runSample(
        List("-v", "-n"),
        first.events.map { case (_, name) => new TestSelector(name) }.toArray,
        className
      )
      assertEquals(first.events, second.events)
      assertTrue(
        second.logs.exists(_.contains("1 failed, 0 ignored, 0 total"))
      )
    }
  }
}
