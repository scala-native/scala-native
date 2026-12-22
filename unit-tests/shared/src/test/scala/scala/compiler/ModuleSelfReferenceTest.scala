package scala.compiler

import org.junit.Assert._
import org.junit.Test

object ModuleSelfReferenceTest {
  object Counter {
    val start = 10
    // Refers to the module while it is being constructed
    val next = Counter.start + 1
    var count = 0
    def increment(): Int = { Counter.count += 1; Counter.count }
    def self: AnyRef = Counter
    def viaLambda: () => AnyRef = () => Counter
  }
}

class ModuleSelfReferenceTest {
  import ModuleSelfReferenceTest.Counter

  @Test def moduleRefersToItself(): Unit = {
    assertEquals(11, Counter.next)
    assertEquals(1, Counter.increment())
    assertEquals(2, Counter.increment())
    assertSame(Counter, Counter.self)
    assertSame(Counter, Counter.viaLambda())
  }
}
