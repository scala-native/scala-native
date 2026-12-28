package org.scalanative.testsuite.scala.scalanative

import org.junit.Assert._
import org.junit.Test

// Older Scala 3 compilers crash on this code, also when targeting the JVM (scala/scala3#24936)
class SelfTypeModuleTest {
  import SelfTypeModuleTest._

  @Test def readsMembersOfNestedModule(): Unit = {
    assertEquals("value", Outer.readVal)
    assertEquals("def-x", Outer.callDef)
    assertEquals("def-y", Outer.asFunction("y"))
    assertEquals("deep-z", Outer.callDeep)
  }

  @Test def updatesVarOfNestedModule(): Unit = {
    assertEquals(1, Outer.increment())
    assertEquals(2, Outer.increment())
    assertEquals(2, Outer.Inner.counter)
  }
}

object SelfTypeModuleTest {
  trait Base { self: Outer.type =>
    import Inner._

    def readVal: String = value
    def callDef: String = method("x")
    def asFunction: String => String = method
    def increment(): Int = { counter += 1; counter }
    def callDeep: String = {
      import Deep._
      deepMethod("z")
    }
  }

  object Outer extends Base {
    object Inner {
      val value = "value"
      var counter = 0
      def method(arg: String): String = "def-" + arg

      object Deep {
        def deepMethod(arg: String): String = "deep-" + arg
      }
    }
  }
}
