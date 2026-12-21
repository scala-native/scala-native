package scala.scalanative.cli.utils

import org.junit.Assert._
import org.junit.Test

class LinktimePropertyParserTest {

  @Test def handleBooleanValueTypesCorrectly(): Unit = {
    val input = List("isTesting=true", "isNotTesting=False")
    val expected =
      Map[String, Any]("isTesting" -> "true", "isNotTesting" -> "False")
    val obtained = LinktimePropertyParser.parseAll(input)
    assertTrue(obtained.contains(expected))
  }

  @Test def keepWholeValue(): Unit = {
    val input = List("a=b=c", "multi=first\nsecond", "empty=")
    val expected = Map[String, Any](
      "a" -> "b=c",
      "multi" -> "first\nsecond",
      "empty" -> ""
    )
    assertEquals(Right(expected), LinktimePropertyParser.parseAll(input))
  }

  @Test def returnErrorOnUndefinedStringPatterns(): Unit = {
    val noEquals = List("key-true")
    val obtainedNoEquals = LinktimePropertyParser.parseAll(noEquals)
    assertTrue(obtainedNoEquals.isLeft)

    val noKey = List("=true")
    val obtainedNoKey = LinktimePropertyParser.parseAll(noKey)
    assertTrue(obtainedNoKey.isLeft)
  }

}
