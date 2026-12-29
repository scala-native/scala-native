package scala.scalanative.concurrent

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.concurrent.atomic._

object AtomicVariableTestScala2 {
  class ObjectPrivate {
    private[this] var state = 7L
    def next(): Long = state.atomic.fetchAdd(1L)
    def nextOfThis(): Long = this.state.atomic.fetchAdd(1L)
  }
}

class AtomicVariableTestScala2 {
  import AtomicVariableTestScala2._

  @Test def objectPrivateFields(): Unit = {
    val value = new ObjectPrivate
    assertEquals(7L, value.next())
    assertEquals(8L, value.nextOfThis())
    assertEquals(9L, value.next())
  }
}
