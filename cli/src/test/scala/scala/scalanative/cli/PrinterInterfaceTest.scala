package scala.scalanative.cli

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.cli.options.PrinterOptions

/** Pins the `scala-native-p` flags released up to 0.5.14. */
class PrinterInterfaceTest {

  private def parse(args: String*): PrinterOptions =
    ScalaNativeP
      .parse(args)
      .getOrElse(
        throw new AssertionError(s"Failed to parse: ${args.mkString(" ")}")
      )

  @Test def defaults(): Unit =
    assertEquals(PrinterOptions(), parse())

  @Test def classNamesAndClasspath(): Unit = {
    val opts = parse("--classpath", "a", "--cp", "b", "Foo", "Bar$")
    assertEquals(List("Foo", "Bar$"), opts.classNames)
    assertEquals(List("a", "b"), opts.classpath)
    assertFalse(opts.usingDefaultClassPath)
  }

  @Test def flags(): Unit = {
    val opts = parse("--from-path", "-v", "Foo.nir")
    assertTrue(opts.fromPath)
    assertTrue(opts.verbose)
    assertEquals(List("Foo.nir"), opts.classNames)
    assertTrue(parse("--verbose").verbose)
  }
}
