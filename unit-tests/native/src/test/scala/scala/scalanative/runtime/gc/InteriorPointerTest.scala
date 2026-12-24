package scala.scalanative.runtime.gc

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.unsafe._

class InteriorPointerTest {
  @Test def boxedInteriorPointersKeepArraysAlive(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()

    val size = 2048
    val pointers = new Array[Ptr[Byte]](16)
    val allocator = new Thread(new Runnable {
      def run(): Unit = {
        var offset = 0
        while (offset < pointers.length) {
          val bytes = Array.fill[Byte](size)(90.toByte)
          pointers(offset) = bytes.at(offset)
          offset += 1
        }
      }
    })
    allocator.start()
    allocator.join()

    var round = 0
    while (round < 3) {
      System.gc()
      round += 1
    }

    var offset = 0
    while (offset < pointers.length) {
      var index = 0
      while (index < size - offset) {
        assertEquals(
          s"offset=$offset index=$index",
          90,
          pointers(offset)(index).toInt
        )
        index += 1
      }
      offset += 1
    }
  }

  /* Arrays of at least 8 KiB are large objects. One of more than a block (32
   * KiB) starts a run of blocks, and smaller ones are placed after its end, in
   * the last block of the run.
   */
  @Test def interiorPointersKeepLargeArraysAlive(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()

    val K = 1024
    val sizes = Array(
      8 * K,
      9 * K,
      24 * K,
      40 * K,
      9 * K,
      64 * K,
      16 * K,
      100 * K,
      12 * K,
      1024 * K + 8,
      8 * K,
      5 * 1024 * K,
      20 * K
    )
    // Positions inside an array, in 1/8 of its size, and the last byte
    val positions = 9
    def indexOf(size: Int, position: Int): Int =
      if (position == positions - 1) size - 1
      else (size.toLong * position / (positions - 1)).toInt
    def value(size: Int, index: Int): Byte = (size + index * 31).toByte

    val rounds = 4
    val pointers = new Array[Ptr[Byte]](rounds * sizes.length * positions)
    def allocate(keep: Boolean): Unit = {
      var n = 0
      var round = 0
      while (round < rounds) {
        var s = 0
        while (s < sizes.length) {
          val size = sizes(s)
          val bytes = new Array[Byte](size)
          var i = 0
          while (i < size) {
            bytes(i) = if (keep) value(size, i) else 0
            i += 1
          }
          var position = 0
          while (position < positions) {
            // One array per pointer: nothing else keeps it alive
            if (keep && position == (round * sizes.length + s) % positions)
              pointers(n) = bytes.at(indexOf(size, position))
            n += 1
            position += 1
          }
          s += 1
        }
        round += 1
      }
    }
    def inThread(body: () => Unit): Unit = {
      // join() makes the write visible here
      var failure: Throwable = null
      val thread = new Thread(() =>
        try body()
        catch { case ex: Throwable => failure = ex }
      )
      thread.start()
      thread.join()
      if (failure != null) throw failure
    }

    inThread(() => allocate(keep = true))
    var round = 0
    while (round < 3) {
      System.gc()
      // Would reuse and clear the memory of an array that was freed
      inThread(() => allocate(keep = false))
      round += 1
    }

    var n = 0
    round = 0
    while (round < rounds) {
      var s = 0
      while (s < sizes.length) {
        val size = sizes(s)
        var position = 0
        while (position < positions) {
          val pointer = pointers(n)
          if (pointer != null) {
            val index = indexOf(size, position)
            var i = 0
            while (i < size) {
              if (pointer(i - index) != value(size, i))
                fail(s"size=$size position=$position index=$i")
              i += 1
            }
          }
          n += 1
          position += 1
        }
        s += 1
      }
      round += 1
    }
  }
}
