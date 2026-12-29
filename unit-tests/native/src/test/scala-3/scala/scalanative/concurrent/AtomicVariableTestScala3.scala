package scala.scalanative.concurrent

import scala.annotation.static

import org.junit.Assert.*
import org.junit.Test

import scala.scalanative.concurrent.atomic.*

class AtomicStatics
object AtomicStatics {
  @static var count: Int = 1
  def next() = count.atomic.fetchAdd(1)
}

var topLevelCount = 1

object AtomicOpaque {
  opaque type State <: Int = Int
  object State {
    val Idle: State = 0
    val Running: State = 1
  }
  class Task { @volatile var state: State = State.Idle }
}

class AtomicVariableTestScala3 {
  import AtomicOpaque.*

  @Test def staticFields(): Unit = {
    assertEquals(1, AtomicStatics.next())
    assertEquals(2, AtomicStatics.count.atomic.fetchAdd(1))
    assertEquals(3, AtomicStatics.count)
  }

  @Test def topLevelVariables(): Unit = {
    assertEquals(1, topLevelCount.atomic.fetchAdd(1))
    assertEquals(2, topLevelCount)
  }

  @Test def opaqueTypes(): Unit = {
    val task = new Task
    assertTrue(task.state.atomic.compareAndSet(State.Idle, State.Running))
    assertEquals(State.Running: Int, task.state: Int)
  }

  inline def increment(inline variable: Int): Int = variable.atomic.fetchAdd(1)

  @Test def inlineParameters(): Unit = {
    val array = Array(5)
    assertEquals(5, increment(array(0)))
    assertEquals(6, array(0))
  }

  // The tail of LazyList is updated atomically
  @Test def lazyListTail(): Unit = {
    val list = LazyList.from(1).take(1000)
    assertEquals(500500, list.sum)
    assertEquals(500500, list.sum)
  }
}
