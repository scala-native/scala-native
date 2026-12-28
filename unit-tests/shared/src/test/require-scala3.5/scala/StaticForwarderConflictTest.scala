package scala

import scala.annotation.{static, targetName}

import org.junit.Assert.assertEquals
import org.junit.Test

private class StaticWithForwarder
private object StaticWithForwarder {
  @static def foo: String = "static"
  // Would have a static forwarder with the same name in the companion class
  @targetName("foo") def fooInstance: String = "instance"
}

class StaticForwarderConflictTest {

  // Scala 3 partest run/i19394
  @Test def staticMethodTakesPrecedenceOverForwarder(): Unit = {
    import scala.reflect.Selectable.reflectiveSelectable
    assertEquals("static", StaticWithForwarder.foo)
    assertEquals("instance", StaticWithForwarder.fooInstance)
    assertEquals(
      "instance",
      StaticWithForwarder.asInstanceOf[{ def foo: String }].foo
    )
  }
}
