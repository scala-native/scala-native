package scala.scalanative
package build

import scala.collection.mutable
import scala.concurrent.Await
import scala.concurrent.duration._

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.BuildThreads.Implicits.global
import scala.scalanative.linker.{ClassLoader, Reach, ReachabilityAnalysis}
import scala.scalanative.util.Scope

/** Programs that don't start threads are linked again without multithreading,
 *  unless it's configured.
 */
class MultithreadingDetectionTest extends LinkerSpec {
  import MultithreadingDetectionTest._

  private val singleThreaded = Map(
    "Test.scala" ->
      """object Test {
        |  def main(args: Array[String]): Unit = println(args.toList)
        |}""".stripMargin
  )
  private val multiThreaded = Map(
    "Test.scala" ->
      """object Test {
        |  def main(args: Array[String]): Unit =
        |    new Thread(() => println("Hello")).start()
        |}""".stripMargin
  )

  @Test def linkingAgainWithSameClassLoader(): Unit =
    link("Test", singleThreaded, _.withMultithreading(false)) {
      (config, expected) =>
        def linkWith(multithreading: Boolean, loader: ClassLoader) = {
          val linkConfig =
            config.withCompilerConfig(_.withMultithreading(multithreading))
          Reach(linkConfig, ScalaNative.entries(linkConfig), loader) match {
            case result: ReachabilityAnalysis.Result => result
            case _ => throw new AssertionError("Expected code to link")
          }
        }
        def names(result: ReachabilityAnalysis.Result) =
          result.defns.map(_.name).toSet
        // Shown, paths in the debug info of each loader are never equal
        def shown(result: ReachabilityAnalysis.Result) =
          result.defns.map(defn => defn.name -> defn.show).toMap

        Scope { implicit in =>
          val loader = ClassLoader.fromDisk(config)
          val withThreads = linkWith(multithreading = true, loader)
          val relinked = linkWith(multithreading = false, loader)

          assertNotEquals(names(withThreads), names(relinked))
          assertEquals(names(expected), names(relinked))
          val relinkedShown = shown(relinked)
          shown(expected).foreach {
            case (name, defn) => assertEquals(defn, relinkedShown(name))
          }
        }
    }

  @Test def reportsOnlyFinalResult(): Unit = {
    assertEquals(
      Seq("Linking detect", "Linking false", "Discovered"),
      linkingSteps(singleThreaded)
    )
    assertEquals(
      Seq("Linking detect", "Discovered"),
      linkingSteps(multiThreaded)
    )
  }

  /** Links and reports logged by a build, which ends before the optimizer. */
  private def linkingSteps(sources: Map[String, String]): Seq[String] =
    link("Test", sources, _.withOptimize(false)) { (config, _) =>
      val steps = mutable.ListBuffer.empty[String]
      val logger = Logger(
        traceFn = _ => (),
        debugFn = _ => (),
        infoFn = {
          case LinkingMessage(multithreading) =>
            steps += s"Linking $multithreading"
          case msg if msg.startsWith("Discovered ") => steps += "Discovered"
          case "Optimizing skipped"                 => throw new Linked
          case _                                    => ()
        },
        warnFn = _ => (),
        errorFn = _ => ()
      )
      Scope { implicit in =>
        val result = Build.build(
          config.withModuleName("test").withLogger(logger)
        )
        val failure = Await.ready(result, 5.minutes).value.get.failed.get
        assertTrue(failure.toString(), failure.isInstanceOf[Linked])
      }
      steps.toList
    }
}

object MultithreadingDetectionTest {
  private val LinkingMessage =
    """Linking \(multithreadingEnabled=(\w+)\).*""".r

  private class Linked extends RuntimeException
}
