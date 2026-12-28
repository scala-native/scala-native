package scala.scalanative.junit

import sbt.testing._

import scala.collection.mutable.ListBuffer
import scala.concurrent.ExecutionContext.Implicits.global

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

class SelectorMultiSelectAssertions {
  private val sampleFqcn = classOf[SelectorMultiSelectSample].getName

  private final case class RunOutcome(
      events: List[(Status, String)],
      logs: List[String],
      lifecycle: List[String]
  )

  private def runSample(
      args: List[String],
      selectors: Array[Selector]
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

    val runner = framework.runner(
      args.toArray,
      Array.empty,
      JUnitTestPlatformImpl.getClassLoader
    )
    val tasks = runner.tasks(
      Array(new TaskDef(sampleFqcn, junitFp, true, selectors))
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
    assertTrue(
      bySelector.events.forall(_._1 == Status.Ignored)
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
        byWildcardAndDecoded.events.collect { case (Status.Success, n) => n }.toSet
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
}
