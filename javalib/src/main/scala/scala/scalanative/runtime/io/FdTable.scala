package scala.scalanative.runtime.io

import java.util.Arrays

/** A value per descriptor, null where none is set. Writers hold their owner's
 *  lock; [[apply]] can be called without it.
 *
 *  Values are kept in small chunks, as descriptors can be sparse: Windows
 *  socket handles are multiples of 4, shared with every other kind of handle.
 *  One array for all of them would reach 1 MB with 10,000 sockets, a size Boehm
 *  GC can fail to place in a heap with many false pointers.
 */
private[io] final class FdTable[T <: AnyRef] {
  import FdTable._

  // Replaced to add a chunk, so readers without the lock see it initialized.
  @volatile private var chunks = new Array[Array[AnyRef]](1)

  def apply(fd: Int): T = {
    val chunk = chunkOf(fd)
    val value = if (chunk == null) null else chunk(fd & ChunkMask)
    value.asInstanceOf[T]
  }

  def update(fd: Int, value: T): Unit = {
    val chunk = chunkOf(fd)
    if (chunk != null) chunk(fd & ChunkMask) = value
    else if (value != null) addChunk(fd)(fd & ChunkMask) = value
  }

  /** Calls `f` with every descriptor that has a value; `f` may change it. */
  def foreach(f: (Int, T) => Unit): Unit = {
    val all = chunks
    for (index <- 0 until all.length; chunk = all(index) if chunk != null)
      for (i <- 0 until ChunkSize) {
        val value = chunk(i)
        if (value != null) f((index << ChunkShift) | i, value.asInstanceOf[T])
      }
  }

  private def chunkOf(fd: Int): Array[AnyRef] = {
    val all = chunks
    val index = fd >>> ChunkShift
    if (index < all.length) all(index) else null
  }

  private def addChunk(fd: Int): Array[AnyRef] = {
    val index = fd >>> ChunkShift
    val chunk = new Array[AnyRef](ChunkSize)
    val all = Arrays.copyOf(chunks, grownSize(chunks.length, index))
    all(index) = chunk
    chunks = all
    chunk
  }
}

private[io] object FdTable {
  private final val ChunkShift = 8
  private final val ChunkSize = 1 << ChunkShift
  private final val ChunkMask = ChunkSize - 1
}
