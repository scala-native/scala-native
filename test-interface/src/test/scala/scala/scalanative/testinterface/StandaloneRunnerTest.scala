package scala.scalanative.testinterface

import org.junit.Assert._
import org.junit.Test

class StandaloneRunnerTest {
  private val JUnitClassName = "com.novocode.junit.JUnitFramework"

  private def run(patterns: String*)(args: (Option[String], String)*): Int =
    StandaloneRunner.run(
      Command.Standalone(
        patterns = patterns.toList,
        frameworkArgs = args.toList
      )
    )

  private def find(name: String) =
    TestDiscovery.findFramework(TestDiscovery.frameworks(), name)

  @Test def findsFrameworkByName(): Unit = {
    for (name <- Seq("junit", "JUnit", JUnitClassName))
      assertEquals(name, Right(JUnitClassName), find(name).map(_.className))
    assertTrue(find("missing").isLeft)
  }

  @Test def findsTestClasses(): Unit = {
    val names = TestDiscovery
      .frameworks()
      .flatMap(f => TestDiscovery.testClasses(f.framework))
      .map(_.fullyQualifiedName())
    assertEquals("no duplicates", names.distinct, names)
    assertTrue(names.contains(classOf[StandaloneRunnerTest].getName()))
    assertTrue(names.contains(classOf[CommandTest].getName()))
  }

  @Test def runsMatchingClasses(): Unit =
    assertEquals(
      StandaloneRunner.Passed,
      run("*.CommandTest")(None -> "-v", Some("junit") -> "-v")
    )

  @Test def reportsNoTests(): Unit =
    assertEquals(StandaloneRunner.NotRun, run("NoSuchTest")())

  @Test def reportsUnknownFramework(): Unit =
    assertEquals(
      StandaloneRunner.NotRun,
      run("*.CommandTest")(Some("missing") -> "-v")
    )
}
