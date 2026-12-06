package java.util.concurrent

import org.junit.Assert._
import org.junit.Test

class LinkedTransferQueueHeadCleanupTest {
  @Test def isEmptyUnlinksTheMatchedPrefix(): Unit = {
    import LinkedTransferQueueNodeLinks._

    val queue = new LinkedTransferQueue[Object]()
    val dummy = headOf(queue)
    assertTrue(queue.isEmpty())
    assertNull(nextOf(dummy))

    val element = new Object()
    assertTrue(queue.offer(element))
    assertSame(dummy, headOf(queue))
    val data = nextOf(dummy)
    assertNotNull(data)

    assertFalse(queue.isEmpty())
    assertSame("first live node should become the head", data, headOf(queue))
    assertSame(
      "detached sentinel should not retain the live queue",
      dummy,
      nextOf(dummy)
    )

    assertFalse(queue.isEmpty())
    assertNull(nextOf(data))
    assertSame(element, queue.poll())
    assertTrue(queue.isEmpty())
  }
}
