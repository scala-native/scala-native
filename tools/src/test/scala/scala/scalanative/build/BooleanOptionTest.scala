package scala.scalanative.build

import org.junit.Assert._
import org.junit.Test

class BooleanOptionTest {
  @Test def parsesNumbersAndWords(): Unit = {
    for (value <- Seq("1", "true", "TRUE", " True "))
      assertEquals(value, Right(true), BooleanOption.tryParse(value))
    for (value <- Seq("0", "false", "FALSE", " False "))
      assertEquals(value, Right(false), BooleanOption.tryParse(value))
  }

  @Test def rejectsOtherValues(): Unit = {
    for (value <- Seq("", "yes", "no", "2", "truthy"))
      assertTrue(value, BooleanOption.tryParse(value).isLeft)
    assertThrows(
      classOf[IllegalArgumentException],
      () => BooleanOption.parse("yes")
    )
  }
}
