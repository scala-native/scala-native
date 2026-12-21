package scala.scalanative.cli.utils

import org.junit.Assert._
import org.junit.Test

class LinktimePropertyParserTest {
  import LinktimePropertyParser.parse

  @Test def keepsValuesAsStrings(): Unit = {
    assertEquals("isTesting" -> "true", parse("isTesting=true"))
    assertEquals("isNotTesting" -> "False", parse("isNotTesting=False"))
  }

  @Test def keepWholeValue(): Unit = {
    assertEquals("a" -> "b=c", parse("a=b=c"))
    assertEquals("multi" -> "first\nsecond", parse("multi=first\nsecond"))
    assertEquals("empty" -> "", parse("empty="))
  }

  @Test def rejectsMissingKey(): Unit =
    for (property <- Seq("key-true", "=true"))
      assertTrue(scala.util.Try(parse(property)).isFailure)
}
