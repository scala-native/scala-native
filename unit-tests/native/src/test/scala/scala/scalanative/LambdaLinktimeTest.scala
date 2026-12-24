package scala.scalanative

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo

class LambdaLinktimeTest {
  // The body of the lambda might be embedded in its class
  @Test def lambdaWithLinktimeCondition(): Unit = {
    val k = 40
    val f: Int => Int = x => if (LinktimeInfo.isWindows) x + k else k + x
    assertEquals(42, f(2))
  }
}
