package org.scalanative.testsuite.javalib.nio.channels

import java.io.{File, FileInputStream, FileOutputStream, RandomAccessFile}
import java.nio.ByteBuffer
import java.nio.channels._
import java.nio.charset.StandardCharsets
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.{
  AccessDeniedException, FileAlreadyExistsException, Files, LinkOption,
  NoSuchFileException, Path, Paths, StandardOpenOption
}
import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch, TimeUnit}
import java.{lang => jl}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Ignore, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper._

object FileChannelTest {

  private var fileChannelTestDirString: String = _

  /* Magic value from external reality, not from SN software ecology.
   * Must match OS size for inOutFileName and be kept in sync manually.
   */
  private final val expectedFileSize = 655
  private val inOutFileName = "FileChannelsTestData.jar"

  private def makeFileChannelTestDirs(): String = {
    val orgDir = Files.createTempDirectory("scala-native-testsuite")
    val javalibDir = orgDir.resolve("javalib")
    val testDirRootPath = javalibDir
      .resolve("java")
      .resolve("nio")
      .resolve("channels")
      .resolve("FileChannelTest")

    val testDirSrcPath = testDirRootPath.resolve("src")
    val testDirDstPath = testDirRootPath.resolve("dst")

    Files.createDirectories(testDirRootPath)

    Files.createDirectory(testDirSrcPath)
    Files.createDirectory(testDirDstPath)

    testDirRootPath.toString()
  }

  private def provisionFileChannelTestData(fcTestDir: String): Unit = {
    // In JVM, cwd is set to unit-tests/jvm/[scala-version]
    val inputRootDir =
      if (Platform.executingInJVM) "../.."
      else "unit-tests"

    val inputSubDirs =
      s"shared/src/test/resources/testsuite/javalib/java/nio/channels/"

    val inputDir = s"${inputRootDir}/${inputSubDirs}"

    val inputFileName = s"${inputDir}/${inOutFileName}"

    val outputFileName = s"${fcTestDir}/src/${inOutFileName}"

    Files.copy(Paths.get(inputFileName), Paths.get(outputFileName))
  }

  private def filesHaveSameContents(file1: String, file2: String): Boolean = {
    val raf1 = new RandomAccessFile(file1, "r")
    try {
      val raf2 = new RandomAccessFile(file2, "r")
      try {
        val ch1 = raf1.getChannel()
        val ch2 = raf2.getChannel()
        val commonSize = ch1.size()

        if (commonSize != ch2.size()) {
          false
        } else {
          val m1 = ch1.map(FileChannel.MapMode.READ_ONLY, 0L, commonSize)
          val m2 = ch2.map(FileChannel.MapMode.READ_ONLY, 0L, commonSize)

          m1.equals(m2)
        }
      } finally {
        raf2.close()
      }
    } finally {
      raf1.close()
    }
  }

  @BeforeClass
  def beforeClass(): Unit = {

    fileChannelTestDirString = makeFileChannelTestDirs()

    provisionFileChannelTestData(fileChannelTestDirString)
  }
}

class FileChannelTest {
  import FileChannelTest._

  def withTemporaryDirectory(fn: Path => Unit): Unit = {
    val file = File.createTempFile("test", ".tmp")
    assertTrue(file.delete())
    assertTrue(file.mkdir())
    fn(file.toPath)
  }

  @Test def openChannelAllowsMoveAndDelete(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      val g = dir.resolve("g")
      Files.write(f, Array[Byte](1, 2, 3))
      val channel = FileChannel.open(f, StandardOpenOption.READ)
      try {
        Files.move(f, g)
        assertTrue("moved", Files.exists(g))
        Files.delete(g)
        assertFalse("deleted", Files.exists(g))
      } finally channel.close()

      Files.write(f, Array[Byte](1, 2, 3))
      val in = Files.newInputStream(f)
      try {
        Files.delete(f)
        assertFalse("deleted while stream open", Files.exists(f))
      } finally in.close()
    }
  }

  @Test def deleteOnCloseDeletesMovedFile(): Unit = {
    assumeTrue("deletes by handle on Windows", Platform.isWindows)
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      val g = dir.resolve("g")
      Files.write(f, Array[Byte](1))
      val channel = FileChannel.open(
        f,
        StandardOpenOption.READ,
        StandardOpenOption.DELETE_ON_CLOSE
      )
      Files.move(f, g)
      Files.write(f, Array[Byte](2))
      channel.close()
      assertTrue("replacement kept", Files.exists(f))
      assertFalse("moved file deleted", Files.exists(g))
    }
  }

  @Test def fileChannelCanReadBufferFromFile(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      val bytes = Array.apply[Byte](1, 2, 3, 4, 5)
      Files.write(f, bytes)
      assertTrue(Files.getAttribute(f, "size") == 5)

      val channel = FileChannel.open(f)
      val buffer = ByteBuffer.allocate(5)

      val bread = channel.read(buffer)
      buffer.flip()

      assertTrue(buffer.limit() == 5)
      assertTrue(buffer.position() == 0)
      assertTrue(bread == 5L)
      assertTrue(buffer.array() sameElements bytes)

      channel.close()
    }
  }

  @Test def fileChannelCanReadBuffersFromFile(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      val bytes = Array.apply[Byte](1, 2, 3, 4, 5)
      Files.write(f, bytes)
      assertTrue(Files.getAttribute(f, "size") == 5)

      val channel = FileChannel.open(f)

      val offset = 1
      val limit = 2
      val dsts = Array[ByteBuffer](
        ByteBuffer.allocate(1),
        ByteBuffer.allocate(2),
        ByteBuffer.allocate(3),
        ByteBuffer.allocate(4)
      )

      val bread = channel.read(dsts, offset, limit)
      dsts.foreach(_.flip())

      assertTrue(bread == 5L)

      assertTrue(dsts(0).remaining() == 0)
      assertTrue(dsts(1).remaining() == 2)
      assertTrue(dsts(2).remaining() == 3)
      assertTrue(dsts(3).remaining() == 0)

      assertTrue(dsts(1).array() sameElements Array[Byte](1, 2))
      assertTrue(dsts(2).array() sameElements Array[Byte](3, 4, 5))

      channel.close()
    }
  }

  @Test def fileChannelCanWriteToFile(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      val offset = 1
      val limit = 3
      val srcs = Array[ByteBuffer](
        ByteBuffer.wrap(Array[Byte](1)),
        ByteBuffer.wrap(Array[Byte](2, 3)),
        ByteBuffer.wrap(Array[Byte](4, 5, 6)),
        ByteBuffer.wrap(Array[Byte](7, 8, 9, 10))
      )
      val channel =
        FileChannel.open(f, StandardOpenOption.WRITE, StandardOpenOption.CREATE)

      val expected = Array[Byte](2, 3, 4, 5, 6)
      var written = 0
      while (written < expected.length) {
        written += channel.write(srcs, offset, limit).toInt
      }

      val in = Files.newInputStream(f)
      var i = 0
      while (i < expected.length) {
        assertTrue(in.read() == expected(i))
        i += 1
      }
    }
  }

  @Test def fileChannelCanWriteBuffersToFile(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      val bytes = Array.apply[Byte](1, 2, 3, 4, 5)
      val src = ByteBuffer.wrap(bytes)
      val channel =
        FileChannel.open(f, StandardOpenOption.WRITE, StandardOpenOption.CREATE)
      while (src.remaining() > 0) channel.write(src)

      val in = Files.newInputStream(f)
      var i = 0
      while (i < bytes.length) {
        assertTrue(in.read() == bytes(i))
        i += 1
      }

    }
  }

  @Test def fileChannelCanWriteReadOnlyByteBufferToFile(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      val bytes = Array.apply[Byte](1, 2, 3, 4, 5)
      val src = ByteBuffer.wrap(bytes).asReadOnlyBuffer()
      val channel =
        FileChannel.open(f, StandardOpenOption.WRITE, StandardOpenOption.CREATE)
      while (src.remaining() > 0) channel.write(src)

      val in = Files.newInputStream(f)
      var i = 0
      while (i < bytes.length) {
        assertTrue(in.read() == bytes(i))
        i += 1
      }

    }
  }

  @Test def fileChannelCanOverwriteFile(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("file")
      Files.write(f, "hello, world".getBytes("UTF-8"))

      val bytes = "goodbye".getBytes("UTF-8")
      val src = ByteBuffer.wrap(bytes)
      val channel =
        FileChannel.open(f, StandardOpenOption.WRITE, StandardOpenOption.CREATE)
      while (src.remaining() > 0) channel.write(src)

      val in = Files.newInputStream(f)
      var i = 0
      while (i < bytes.length) {
        assertTrue(in.read() == bytes(i))
        i += 1
      }
    }
  }

  @Test def fileChannelWritesAtTheBeginningUnlessOtherwiseSpecified(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "abcdefgh".getBytes("UTF-8"))
      val lines = Files.readAllLines(f)
      assertTrue(lines.size() == 1)
      assertTrue(lines.get(0) == "abcdefgh")

      val c = FileChannel.open(f, StandardOpenOption.WRITE)
      val src = ByteBuffer.wrap("xyz".getBytes("UTF-8"))
      while (src.remaining() > 0) c.write(src)

      val newLines = Files.readAllLines(f)
      assertTrue(newLines.size() == 1)
      assertTrue(newLines.get(0) == "xyzdefgh")
    }
  }

  @Test def cannotCombineAppendAndTruncateExisting(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      assertThrows(
        classOf[IllegalArgumentException],
        FileChannel.open(
          f,
          StandardOpenOption.APPEND,
          StandardOpenOption.TRUNCATE_EXISTING
        )
      )
    }
  }

  @Test def cannotCombineAppendAndRead(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      assertThrows(
        classOf[IllegalArgumentException],
        FileChannel.open(f, StandardOpenOption.APPEND, StandardOpenOption.READ)
      )
    }
  }

  @Test def canRelativeWriteToChannelWithAppend(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "hello, ".getBytes("UTF-8"))

      val lines = Files.readAllLines(f)
      assertTrue(lines.size() == 1)
      assertTrue(lines.get(0) == "hello, ")

      val bytes = "world".getBytes("UTF-8")
      val src = ByteBuffer.wrap(bytes)
      val channel = FileChannel.open(f, StandardOpenOption.APPEND)
      while (src.remaining() > 0) channel.write(src)

      val newLines = Files.readAllLines(f)
      assertTrue(newLines.size() == 1)
      assertTrue(newLines.get(0) == "hello, world")
    }
  }

  // Issue #3316
  @Test def canRepositionChannelThenRelativeWriteAppend(): Unit = {
    withTemporaryDirectory { dir =>
      val prefix = "Γειά "
      val suffix = "σου Κόσμε"
      val message = s"${prefix}${suffix}"

      val prefixBytes = prefix.getBytes("UTF-8") // Greek uses 2 bytes per char
      val suffixBytes = suffix.getBytes("UTF-8")

      val f = dir.resolve("rePositionThenAppend.txt")
      Files.write(f, prefixBytes)

      val lines = Files.readAllLines(f)
      assertEquals("lines size", 1, lines.size())
      assertEquals("lines content", prefix, lines.get(0))

      val channel = Files.newByteChannel(
        f,
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE,
        StandardOpenOption.APPEND
      )

      try {
        // channel must start off positioned at EOF.
        val positionAtOpen = channel.position()
        assertEquals("position at open", channel.size(), positionAtOpen)

        /* Java 8 SeekableByteChannel description says:
         *   Setting the channel's position is not recommended when connected
         *   to an entity, typically a file, that is opened with the APPEND
         *   option.
         *
         * JVM re-inforces this caution by "position(pos)" on a channel
         * opened for APPEND silently not actually move the position; it is
         * a no-op.
         */
        channel.position(0L)

        assertEquals("reposition", positionAtOpen, channel.position())

        val src = ByteBuffer.wrap(suffixBytes)

        while (src.remaining() > 0)
          channel.write(src)

        val newLines = Files.readAllLines(f)
        assertEquals("Second lines size", 1, newLines.size())

        // Verify append happened at expected place; end of line, not beginning
        assertEquals("Second lines content", message, newLines.get(0))

      } finally {
        channel.close()
      }
    }
  }

  @Test def canAbsoluteWriteToChannel(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "hello, ".getBytes("UTF-8"))

      val lines = Files.readAllLines(f)
      assertTrue(lines.size() == 1)
      assertTrue(lines.get(0) == "hello, ")

      val bytes = "world".getBytes("UTF-8")
      val src = ByteBuffer.wrap(bytes)
      val channel = FileChannel.open(f, StandardOpenOption.WRITE)

      try {
        val preWritePos = channel.position()
        assertEquals("pre-write position", 0, preWritePos)

        channel.write(src, 3)

        // Absolute write without APPEND should not move current position.
        assertEquals("post-write position", preWritePos, channel.position())

        val bytes2 = "%".getBytes("UTF-8")
        val src2 = ByteBuffer.wrap(bytes2)

        channel.write(src2)
      } finally channel.close()

      val newLines = Files.readAllLines(f)
      assertEquals("size", 1, newLines.size())
      assertEquals("content", "%elworld", newLines.get(0))
    }
  }

  @Test def canAbsoluteWriteToChannelWithAppend(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "hello, ".getBytes("UTF-8"))

      val lines = Files.readAllLines(f)
      assertTrue(lines.size() == 1)
      assertTrue(lines.get(0) == "hello, ")

      val bytes = "world".getBytes("UTF-8")
      val src = ByteBuffer.wrap(bytes)
      val channel = FileChannel.open(f, StandardOpenOption.APPEND)

      try {
        val preWritePos = channel.position()
        assertEquals("pre-write position", preWritePos, channel.size()) // EOF

        val nWritten = channel.write(src, 2) // write at absolute position
        assertEquals("bytes written", bytes.size, nWritten)

        /* Absolute write with APPEND uses a logical "current position" of EOF
         * not an absolute number qua position, such as 42.
         *
         * Using this understanding, the "current position" has not moved
         * from EOF, even though the absolute position has been updated
         * to the new EOF.
         */

        assertEquals("post-write position", channel.size(), channel.position())

        val bytes2 = "!".getBytes("UTF-8")
        val src2 = ByteBuffer.wrap(bytes2)

        channel.write(src2) // APPEND relative write should be at EOF.
      } finally channel.close()

      val newLines = Files.readAllLines(f)
      assertEquals("size", 1, newLines.size())

      /* Welcome to the realm of Ὀϊζύς (Oizys), goddess of misery,
       * anxiety, grief, depression, and misfortune.
       *
       * Skipping lightly over _lots_ of complexity, operating systems
       * and their file systems differ in allowing the absolute write or not.
       * Branching on all supported operating systems and each of _their_
       * file systems is simply not feasible.
       *
       * The important part is that the relative write happened at EOF
       * and the absolute write happened at a believable place, even
       * if the re-position of that write was a no-op.
       */

      val content = newLines.get(0)

      assertTrue(
        s"unexpected content '${content}'",
        (content == "heworld!") // write at absolute position happened
          || (content == "hello, world!") // write happed at EOF.
      )
    }
  }

  // Issue #4385
  @Test def absoluteReadShouldNotChangeChannelPosition(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "hello, world!".getBytes("UTF-8"))

      val channel = FileChannel.open(f, StandardOpenOption.READ)
      try {
        // Set position to 2
        channel.position(2)
        val preReadPos = channel.position()
        assertEquals("pre-read position", 2, preReadPos)

        // Absolute read at position 7 — should NOT change channel position
        val dst = ByteBuffer.allocate(5)
        val bytesRead = channel.read(dst, 7)
        assertEquals("bytes read", 5, bytesRead)
        assertEquals("read content", "world", new String(dst.array(), 0, 5))

        // Channel position must be unchanged after absolute read
        assertEquals(
          "position after absolute read",
          preReadPos,
          channel.position()
        )

        // A subsequent relative read should read from the original position
        val dst2 = ByteBuffer.allocate(3)
        channel.read(dst2)
        assertEquals(
          "relative read content",
          "llo",
          new String(dst2.array(), 0, 3)
        )
      } finally channel.close()
    }
  }

  // Ensure relative read still advances position after untangling from absolute read
  @Test def relativeReadShouldAdvanceChannelPosition(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "abcdefghij".getBytes("UTF-8"))

      val channel = FileChannel.open(f, StandardOpenOption.READ)
      try {
        assertEquals("initial position", 0, channel.position())

        // First relative read: should advance position by 3
        val dst1 = ByteBuffer.allocate(3)
        val n1 = channel.read(dst1)
        assertEquals("first read bytes", 3, n1)
        assertEquals(
          "first read content",
          "abc",
          new String(dst1.array(), 0, 3)
        )
        assertEquals("position after first read", 3, channel.position())

        // Second relative read: should continue from position 3
        val dst2 = ByteBuffer.allocate(4)
        val n2 = channel.read(dst2)
        assertEquals("second read bytes", 4, n2)
        assertEquals(
          "second read content",
          "defg",
          new String(dst2.array(), 0, 4)
        )
        assertEquals("position after second read", 7, channel.position())
      } finally channel.close()
    }
  }

  @Test def writeOfMultipleBuffersReturnsTotalBytesWritten(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")

      val data = Array("Parsley", "sage", "rosemary", "thyme")

      val nbytes = new Array[Int](data.size)
      for (j <- 0 until data.size)
        nbytes(j) = data(j).size

      val srcs = new Array[ByteBuffer](data.size)
      for (j <- 0 until data.size)
        srcs(j) = ByteBuffer.wrap(data(j).getBytes("UTF-8"))

      val expectedTotalWritten = nbytes.sum

      val channel =
        FileChannel.open(f, StandardOpenOption.CREATE, StandardOpenOption.WRITE)

      try {
        val nWritten = channel.write(srcs, 0, srcs.size)
        assertEquals("total bytes written", expectedTotalWritten, nWritten)
      } finally channel.close()
    }
  }

  @Test def canMoveFilePointer(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "hello".getBytes("UTF-8"))
      val channel = new RandomAccessFile(f.toFile(), "rw").getChannel()
      assertEquals(0, channel.position())
      channel.position(3)
      assertEquals(3, channel.position())
      channel.write(ByteBuffer.wrap("a".getBytes()))

      channel.close()

      val newLines = Files.readAllLines(f)
      assertTrue(newLines.size() == 1)
      assertTrue(newLines.get(0) == "helao")
    }
  }

  @Test def getChannelFromFileInputStreamCoherency(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      val bytes = Array.apply[Byte](1, 2, 3, 4, 5)
      Files.write(f, bytes)
      val in = new FileInputStream(f.toString())
      val channel = in.getChannel()
      val read345 = ByteBuffer.allocate(3)

      in.read()
      in.read()
      channel.read(read345)

      var i = 2
      while (i < bytes.length) {
        assertEquals(f"Byte#$i", bytes(i), read345.get(i - 2))
        i += 1
      }
    }
  }

  @Test def getChannelFromFileOutputStreamCoherency(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      val out = new FileOutputStream(f.toString())
      val channel = out.getChannel()

      val bytes = Array.apply[Byte](1, 2, 3, 4, 5)

      var i = 0
      while (i < 3) {
        out.write(bytes(i))
        i += 1
      }
      while (i < bytes.length) {
        channel.write(ByteBuffer.wrap(Array[Byte](bytes(i))))
        i += 1
      }
      channel.close()
      val readb = Files.readAllBytes(f)
      assertTrue(bytes sameElements readb)
    }
  }

  @Test def fileChannelThrowsAccessDeniedForReadOnly(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("file")
      Files.write(f, "hello, world".getBytes("UTF-8"))

      val sroStatus = f.toFile().setReadOnly()
      assertTrue("setReadOnly failed", sroStatus)

      assumeNotRoot()
      assertThrows(
        f.toString(),
        classOf[AccessDeniedException],
        FileChannel.open(f, StandardOpenOption.WRITE)
      )
    }
  }

  // Issue #3328
  @Test def sizeQueryDoesNotChangeCurrentPosition(): Unit = {
    withTemporaryDirectory { dir =>
      // To illustrate the problem, data file must exist and not be empty.
      val data = s"They were the best of us."

      val f = dir.resolve("sizeQuery.txt")
      Files.write(f, data.getBytes("UTF-8"))

      val lines = Files.readAllLines(f)
      assertEquals("lines size", 1, lines.size())
      assertEquals("lines content", data, lines.get(0))

      val channel = Files.newByteChannel(f, StandardOpenOption.READ)

      try {
        val positionAtOpen = channel.position()
        assertEquals("position before", 0, positionAtOpen)
        assertEquals("size()", data.size, channel.size()) // pos stays same.
        assertEquals("position after", positionAtOpen, channel.position())
      } finally {
        channel.close()
      }
    }
  }

  @Test def mapMethodIsTidy(): Unit = {
    withTemporaryDirectory { dir =>
      val data = s"abcdef"
      val dataBytes = data.getBytes("UTF-8")

      val f = dir.resolve("mapArguments.txt")
      Files.write(f, dataBytes)

      val lines = Files.readAllLines(f)
      assertEquals("lines size", 1, lines.size())
      assertEquals("lines content", data, lines.get(0))

      val channel = FileChannel.open(
        f,
        StandardOpenOption.READ,
        StandardOpenOption.WRITE
      )

      try {
        // Fails where it should
        assertThrows(
          classOf[IllegalArgumentException],
          channel.map(FileChannel.MapMode.READ_WRITE, -1, 0)
        )

        assertThrows(
          classOf[IllegalArgumentException],
          channel.map(FileChannel.MapMode.READ_WRITE, 0, -2)
        )

        assertThrows(
          classOf[IllegalArgumentException],
          channel.map(FileChannel.MapMode.READ_WRITE, 0, Integer.MAX_VALUE + 1)
        )

        // succeeds where it should
        val mappedChan = channel.map(
          FileChannel.MapMode.READ_WRITE,
          0,
          dataBytes.size
        ) // for this test, must be > 0.
        val offset = 2 // two is an arbitrary non-zero position in range.
        assertEquals("mappedChan", dataBytes(offset), mappedChan.get(offset))
      } finally {
        channel.close()
      }
    }
  }

  // Issue #3340
  @Test def mapMethodMapZeroBytes(): Unit = {
    withTemporaryDirectory { dir =>
      val data = s"ABCDEF"
      val dataBytes = data.getBytes("UTF-8")

      val f = dir.resolve("mapZeroBytes.txt")
      Files.write(f, dataBytes)

      val lines = Files.readAllLines(f)
      assertEquals("lines size", 1, lines.size())
      assertEquals("lines content", data, lines.get(0))

      val channel = FileChannel.open(
        f,
        StandardOpenOption.READ,
        StandardOpenOption.WRITE
      )

      try {
        val mappedChan = channel.map(FileChannel.MapMode.READ_WRITE, 0, 0)

        assertThrows(
          classOf[jl.IndexOutOfBoundsException],
          mappedChan.get(0)
        )

      } finally {
        channel.close()
      }
    }
  }

  @Test def cannotTruncateChannelUsingNegativeSize(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("negativeSize.txt")

      val channel = Files.newByteChannel(
        f,
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE
      )

      try {
        assertThrows(
          classOf[IllegalArgumentException],
          channel.truncate(-1)
        )
      } finally {
        channel.close()
      }
    }
  }

  @Test def cannotTruncateChannelOpenedReadOnly(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("truncateReadOnly.txt")
      Files.write(f, "".getBytes("UTF-8")) // "touch" file so it gets created

      val channel = Files.newByteChannel(
        f,
        StandardOpenOption.CREATE,
        StandardOpenOption.READ
      )

      try {
        assertThrows(
          classOf[NonWritableChannelException],
          channel.truncate(0)
        )
      } finally
        channel.close()
    }
  }

  @Test def canTruncateChannelOpenForWrite(): Unit = {
    withTemporaryDirectory { dir =>
      val prefix = "Γειά "
      val suffix = "σου Κόσμε"
      val message = s"${prefix}${suffix}"

      val f = dir.resolve("truncateChannelOpenForWrite.txt")
      Files.write(f, message.getBytes("UTF-8"))

      val lines = Files.readAllLines(f)
      assertEquals("lines size", 1, lines.size())
      assertEquals("lines content", message, lines.get(0))

      val channel = Files.newByteChannel(
        f,
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE
      )

      try {
        val startingSize = channel.size()

        assertEquals(
          "starting size UTF-8",
          startingSize,
          message.getBytes("UTF-8").size
        )

        // channel must start off positioned at beginning of file.
        assertEquals("position at open", 0, channel.position())

        val workingPos = 9L // arbitrary mid-range pos; gives room to move
        channel.position(workingPos)
        assertEquals("first re-position", workingPos, channel.position())

        // Truncate to size greater than current position
        val gtTruncateSize = workingPos + 20
        channel.truncate(gtTruncateSize)
        assertEquals("gtTruncate size", startingSize, channel.size())
        assertEquals("gtTruncate position", workingPos, channel.position())

        // Truncate to size equal to current position
        val eqTruncateSize = workingPos
        channel.truncate(eqTruncateSize)
        assertEquals("eqTruncate size", eqTruncateSize, channel.size())
        assertEquals("eqTruncate position", workingPos, channel.position())

        // Truncate to size less than current position
        val ltTruncateSize = workingPos - 2
        channel.truncate(ltTruncateSize)
        assertEquals("ltTruncate size", ltTruncateSize, channel.size())
        assertEquals("ltTruncate position", ltTruncateSize, channel.position())

      } finally {
        channel.close()
      }
    }
  }

  @Test def canTruncateChannelOpenForAppend(): Unit = {
    withTemporaryDirectory { dir =>
      val prefix = "Γειά "
      val suffix = "σου Κόσμε"
      val message = s"${prefix}${suffix}"

      val f = dir.resolve("truncateChannelOpenForAppend.txt")
      Files.write(f, message.getBytes("UTF-8"))

      val lines = Files.readAllLines(f)
      assertEquals("lines size", 1, lines.size())
      assertEquals("lines content", message, lines.get(0))

      val channel = Files.newByteChannel(
        f,
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE,
        StandardOpenOption.APPEND
      )

      try {
        val startingSize = channel.size()

        // channel must start off positioned at EOF.
        val positionAtOpen = channel.position()
        assertEquals("position at open", startingSize, positionAtOpen)

        // Truncate to size greater than current position
        val gtTruncateSize = startingSize + 20
        channel.truncate(gtTruncateSize)
        assertEquals("gtTruncate size", startingSize, channel.size())
        assertEquals("gtTruncate position", positionAtOpen, channel.position())

        // Truncate to size equal to current position
        val eqTruncateSize = startingSize
        channel.truncate(eqTruncateSize)
        assertEquals("eqTruncate size", eqTruncateSize, channel.size())
        assertEquals("eqTruncate position", positionAtOpen, channel.position())

        val ltTruncateSize = startingSize - 3
        channel.truncate(ltTruncateSize)
        assertEquals("ltTruncate size", ltTruncateSize, channel.size())
        assertEquals("ltTruncate position", ltTruncateSize, channel.position())

      } finally {
        channel.close()
      }
    }
  }

  @Test def canTransferFrom(): Unit = {
    val src =
      s"${fileChannelTestDirString}/src/FileChannelsTestData.jar"

    val dst =
      s"${fileChannelTestDirString}/dst/transferFromResult.jar"

    var srcChannel: FileChannel = null
    var dstChannel: FileChannel = null

    try {
      srcChannel = new FileInputStream(src).getChannel()
      val srcSize = srcChannel.size()
      assertTrue("src size <= 0", srcSize > 0)

      try {
        dstChannel = new FileOutputStream(dst).getChannel()
        val dstBeforePosition = dstChannel.position()

        val nTransferred = dstChannel.transferFrom(srcChannel, 0, srcSize)

        assertEquals("source size", expectedFileSize, srcSize)
        assertEquals("number of bytes transferred", srcSize, nTransferred)
        assertEquals("destination size", srcSize, dstChannel.size())

        val srcAfterPosition = srcChannel.position()
        assertEquals("source position changed", nTransferred, srcAfterPosition)

        val dstAfterPosition = dstChannel.position()
        assertEquals(
          "destination position changed",
          dstBeforePosition,
          dstAfterPosition
        )
      } finally {
        dstChannel.close();
      }
    } finally {
      srcChannel.close();
    }

    assertTrue("file contents are not equal", filesHaveSameContents(src, dst))
  }

  private class InfiniteByteSourceChannel extends ReadableByteChannel {
    private var available = true

    def close(): Unit =
      available = false

    def isOpen(): Boolean = available

    def read(dst: ByteBuffer): Int = {
      val full = dst.limit()
      dst.limit(full)
      dst.position(full)
      full
    }
  }

  private class InfiniteByteSinkChannel extends WritableByteChannel {
    private var available = true

    def close(): Unit =
      available = false

    def isOpen(): Boolean = available

    def write(dst: ByteBuffer): Int = {
      val nWritten = dst.limit()
      dst.position(nWritten)
      nWritten
    }
  }

  @Test def canTransferFromGivenLongCount(): Unit = {
    // Runs on Linux & macOS. Not exercised on FreeBSD.
    assumeFalse(
      "Linux device specific tests are not run on Windows",
      Platform.isWindows
    )
    assumeFalse(
      "Linux device specific tests are not run on Windows",
      Platform.isFreeBSD
    )

    val srcChannel = new InfiniteByteSourceChannel

    val dst =
      if (!Platform.isWindows) "/dev/null"
      else "NUL" // Buyer beware, Test not yet exercised on Windows.

    val dstChannel =
      FileChannel.open(Paths.get(dst), StandardOpenOption.WRITE)

    /* An arbitrary value larger than Integer.MAX_VALUE.
     * To be distinguishable during debugging, should differ from
     * value used in 'canTransferToGivenLongCount()'.
     */
    val MAX_TRANSFER = Integer.MAX_VALUE + 1024L

    try {
      val nTransferred =
        dstChannel.transferFrom(srcChannel, 0L, MAX_TRANSFER)

      assertEquals("number of bytes transferred", MAX_TRANSFER, nTransferred)

    } finally {
      srcChannel.close();
      dstChannel.close();
    }
  }

  @Test def canTransferTo(): Unit = {
    val src =
      s"${fileChannelTestDirString}/src/FileChannelsTestData.jar"

    val dst =
      s"${fileChannelTestDirString}/dst/transferToResult.jar"

    var srcChannel: FileChannel = null
    var dstChannel: FileChannel = null

    try {
      srcChannel = new FileInputStream(src).getChannel()
      val srcSize = srcChannel.size()
      assertTrue("src size <= 0", srcSize > 0)

      try {
        dstChannel = new FileOutputStream(dst).getChannel()
        val srcBeforePosition = srcChannel.position()
        val dstBeforePosition = dstChannel.position()

        val nTransferred = srcChannel.transferTo(0, srcSize, dstChannel)

        assertEquals("source size", expectedFileSize, srcSize)
        assertEquals("number of bytes transferred", srcSize, nTransferred)
        assertEquals("destination size", srcSize, dstChannel.size())

        val srcAfterPosition = srcChannel.position()
        assertEquals(
          "source position changed",
          srcBeforePosition,
          srcAfterPosition
        )

        val dstAfterPosition = dstChannel.position()
        assertEquals(
          "destination position changed",
          nTransferred,
          dstAfterPosition
        )
      } finally {
        dstChannel.close();
      }
    } finally {
      srcChannel.close();
    }

    assertTrue("file contents are not equal", filesHaveSameContents(src, dst))
  }

  /* Make this test available to be run manually. Do not run it in CI
   * because some of the Linux systems there are like macOS and always
   * return 0 bytes read on /dev/zero.
   *
   * The "Platform.isLinux" test is not sufficiently determinative.
   *
   * See what your system of interest does when you run it manually.
   * If you get a zero read count from /dev/zero, then, if you have enough
   * disk space, you can create file > 2 GB and specify it as the 'src'.
   */

  @Ignore
  @Test def canTransferToGivenLongCount(): Unit = {
    assumeTrue("Test is Linux specific", Platform.isLinux)

    /* - macOS seems to always returns 0 bytes read when reading from
     *   character special files, such as /dev/zero.
     *
     * - Neither implemented nor tested on Windows.
     *   bootstrap: Windows probably uses "NUL" instead of "/dev/null"
     *
     * - Neither implemented nor tested on FreeBSD or elsewhere.
     *   Probably similar 0 length issue as macOS.
     */

    val src = "/dev/zero" // Glitch: macOs always reads 0 bytes. Arrgh!
    val srcChannel =
      FileChannel.open(Paths.get(src), StandardOpenOption.READ)

    val dstChannel = new InfiniteByteSinkChannel

    /* An arbitrary value larger than Integer.MAX_VALUE.
     * To be distinguishable during debugging, should differ from
     * value used in 'canTransferFromGivenLongCount()'.
     */
    val MAX_TRANSFER = Integer.MAX_VALUE + 1024L + 109L

    try {
      val nTransferred =
        srcChannel.transferTo(0L, MAX_TRANSFER, dstChannel)

      assertEquals("number of bytes transferred", MAX_TRANSFER, nTransferred)

    } finally {
      srcChannel.close();
      dstChannel.close();
    }
  }

  @Test def absoluteReadPastEndOfFileReturnsMinusOne(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "hello".getBytes("UTF-8"))

      val channel = FileChannel.open(f, StandardOpenOption.READ)
      try {
        channel.position(1)
        val dst = ByteBuffer.allocate(4)
        assertEquals("read at EOF", -1, channel.read(dst, 5))
        assertEquals("read past EOF", -1, channel.read(dst, 100))
        assertEquals("dst position", 0, dst.position())
        assertEquals("channel position", 1L, channel.position())
      } finally channel.close()
    }
  }

  @Test def absoluteReadAndWriteRejectNegativePosition(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "hello".getBytes("UTF-8"))

      val channel = FileChannel.open(
        f,
        StandardOpenOption.READ,
        StandardOpenOption.WRITE
      )
      try {
        assertThrows(
          classOf[IllegalArgumentException],
          channel.read(ByteBuffer.allocate(1), -1L)
        )
        assertThrows(
          classOf[IllegalArgumentException],
          channel.write(ByteBuffer.allocate(1), -1L)
        )
        assertEquals("channel position", 0L, channel.position())
      } finally channel.close()
    }
  }

  @Test def absoluteReadAndWriteOnClosedChannelThrow(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "hello".getBytes("UTF-8"))

      val channel = FileChannel.open(
        f,
        StandardOpenOption.READ,
        StandardOpenOption.WRITE
      )
      channel.close()

      assertThrows(
        classOf[ClosedChannelException],
        channel.read(ByteBuffer.allocate(1), 0L)
      )
      assertThrows(
        classOf[ClosedChannelException],
        channel.write(ByteBuffer.allocate(1), 0L)
      )
    }
  }

  @Test def absoluteWriteShouldNotChangeChannelPosition(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "hello, world!".getBytes("UTF-8"))

      val channel = FileChannel.open(
        f,
        StandardOpenOption.READ,
        StandardOpenOption.WRITE
      )
      try {
        channel.position(3)

        val src = ByteBuffer.wrap("W".getBytes("UTF-8"))
        assertEquals("bytes written", 1, channel.write(src, 7))
        assertEquals("src position", 1, src.position())
        assertEquals("position after write", 3L, channel.position())

        val tail = ByteBuffer.wrap("?".getBytes("UTF-8"))
        assertEquals("bytes written past EOF", 1, channel.write(tail, 15))
        assertEquals("size", 16L, channel.size())
        assertEquals("position after write past EOF", 3L, channel.position())

        val dst = ByteBuffer.allocate(2)
        channel.read(dst)
        assertEquals("relative read", "lo", new String(dst.array(), "UTF-8"))
      } finally channel.close()

      val bytes = Files.readAllBytes(f)
      assertEquals("hello, World!", new String(bytes, 0, 13, "UTF-8"))
      assertEquals('?'.toByte, bytes(15))
    }
  }

  @Test def absoluteReadIntoDirectAndSlicedBuffers(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "abcdefghij".getBytes("UTF-8"))

      val channel = FileChannel.open(f, StandardOpenOption.READ)
      try {
        val direct = ByteBuffer.allocateDirect(3)
        assertEquals("direct bytes read", 3, channel.read(direct, 2))
        direct.flip()
        val fromDirect = new Array[Byte](3)
        direct.get(fromDirect)
        assertEquals("direct content", "cde", new String(fromDirect, "UTF-8"))

        val backing = ByteBuffer.wrap("________".getBytes("UTF-8"))
        backing.position(4)
        val sliced = backing.slice()
        sliced.position(1)
        assertEquals("sliced bytes read", 3, channel.read(sliced, 5))
        assertEquals(
          "sliced content",
          "_____fgh",
          new String(backing.array(), "UTF-8")
        )

        assertEquals("channel position", 0L, channel.position())
      } finally channel.close()
    }
  }

  @Test def absoluteWriteFromDirectAndSlicedBuffers(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "abcdefghij".getBytes("UTF-8"))

      val channel = FileChannel.open(
        f,
        StandardOpenOption.READ,
        StandardOpenOption.WRITE
      )
      try {
        val direct = ByteBuffer.allocateDirect(4)
        direct.put("xXYZ".getBytes("UTF-8"))
        direct.position(1)
        assertEquals("direct bytes written", 3, channel.write(direct, 1))
        assertEquals("direct position", 4, direct.position())

        val backing = ByteBuffer.wrap("____PQR".getBytes("UTF-8"))
        backing.position(4)
        val sliced = backing.slice()
        assertEquals("sliced bytes written", 3, channel.write(sliced, 6))
        assertEquals("sliced position", 3, sliced.position())

        assertEquals("channel position", 0L, channel.position())
      } finally channel.close()

      assertEquals(
        "aXYZefPQRj",
        new String(Files.readAllBytes(f), "UTF-8")
      )
    }
  }

  @Test def transferToShouldNotChangeChannelPosition(): Unit = {
    withTemporaryDirectory { dir =>
      val src = dir.resolve("src")
      val dst = dir.resolve("dst")
      Files.write(src, "abcdefghij".getBytes("UTF-8"))

      val srcChannel = FileChannel.open(src, StandardOpenOption.READ)
      val dstChannel = FileChannel.open(
        dst,
        StandardOpenOption.CREATE_NEW,
        StandardOpenOption.WRITE
      )
      try {
        srcChannel.position(1)
        assertEquals("transferred", 4L, srcChannel.transferTo(3, 4, dstChannel))
        assertEquals("src position", 1L, srcChannel.position())
        assertEquals(
          "transferred up to EOF",
          2L,
          srcChannel.transferTo(8, 100, dstChannel)
        )
        assertEquals("src position after EOF", 1L, srcChannel.position())
      } finally {
        srcChannel.close()
        dstChannel.close()
      }

      assertEquals("defgij", new String(Files.readAllBytes(dst), "UTF-8"))
    }
  }

  @Test def concurrentAbsoluteReadsDoNotDisturbEachOther(): Unit = {
    assumeMultithreadingIsEnabled()
    // Windows positional I/O still moves and restores the shared position.
    assumeFalse("Not atomic on Windows", Platform.isWindows)

    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      val fileSize = 4096
      val data = Array.tabulate[Byte](fileSize)(i => (i % 251).toByte)
      Files.write(f, data)

      val channel = FileChannel.open(f, StandardOpenOption.READ)
      try {
        channel.position(17)

        val nThreads = 4
        val iterations = 2000
        val failures = new java.util.concurrent.atomic.AtomicInteger(0)
        val workerError =
          new java.util.concurrent.atomic.AtomicReference[Throwable](null)

        val threads = Array.tabulate(nThreads) { t =>
          val t0 = new Thread(() => {
            val dst = ByteBuffer.allocate(8)
            var i = 0
            while (i < iterations) {
              val pos = ((t * 997 + i * 31) % (fileSize - 8)).toLong
              dst.clear()
              val n = channel.read(dst, pos)
              var j = 0
              while (j < n) {
                if (dst.get(j) != data(pos.toInt + j))
                  failures.incrementAndGet()
                j += 1
              }
              if (n != 8) failures.incrementAndGet()
              i += 1
            }
          })
          t0.setUncaughtExceptionHandler { (_, e) =>
            workerError.compareAndSet(null, e)
            ()
          }
          t0
        }
        threads.foreach(_.start())
        threads.foreach(_.join())

        val err = workerError.get()
        if (err != null) throw err

        assertEquals("mismatched reads", 0, failures.get())
        assertEquals("channel position", 17L, channel.position())
      } finally channel.close()
    }
  }

  // Issue #5260
  @Test def appendChannelsOnOneFileDoNotOverwriteEachOther(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.createFile(f)

      val ch1 = FileChannel.open(f, StandardOpenOption.APPEND)
      try {
        val ch2 = FileChannel.open(f, StandardOpenOption.APPEND)
        try {
          ch1.write(ByteBuffer.wrap("AAAA".getBytes("UTF-8")))
          ch2.write(ByteBuffer.wrap("BBBB".getBytes("UTF-8")))
          ch1.write(ByteBuffer.wrap("CCCC".getBytes("UTF-8")))
          assertEquals("ch1 position", 12L, ch1.position())
          assertEquals("ch2 position", 12L, ch2.position())
        } finally ch2.close()
      } finally ch1.close()

      val content = new String(Files.readAllBytes(f), "UTF-8")
      assertEquals("content", "AAAABBBBCCCC", content)
    }
  }

  @Test def fileOutputStreamAppendChannelIsPositionedAtEndOfFile(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "0123456789".getBytes("UTF-8"))

      val fos = new FileOutputStream(f.toFile(), true)
      try {
        val channel = fos.getChannel()
        assertEquals("position at open", 10L, channel.position())

        channel.position(2L) // no-op in append mode
        assertEquals("position after reposition", 10L, channel.position())

        fos.write("AB".getBytes("UTF-8"))
        assertEquals("position after write", 12L, channel.position())
      } finally fos.close()

      val content = new String(Files.readAllBytes(f), "UTF-8")
      assertEquals("content", "0123456789AB", content)
    }
  }

  @Test def writeOnlyChannelIsNotReadable(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "hello".getBytes("UTF-8"))

      val channel = FileChannel.open(f, StandardOpenOption.WRITE)
      try {
        val dst = ByteBuffer.allocate(4)
        assertThrows(classOf[NonReadableChannelException], channel.read(dst))
        assertThrows(
          classOf[NonReadableChannelException],
          channel.read(dst, 0L)
        )
        assertThrows(
          classOf[NonReadableChannelException],
          channel.read(Array(dst))
        )
        val sink = Channels.newChannel(new java.io.ByteArrayOutputStream())
        assertThrows(
          classOf[NonReadableChannelException],
          channel.transferTo(0L, 4L, sink)
        )
      } finally channel.close()
    }
  }

  @Test def createIsIgnoredWhenNotWriting(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      assertThrows(
        classOf[NoSuchFileException],
        FileChannel.open(f, StandardOpenOption.READ, StandardOpenOption.CREATE)
      )
      assertThrows(
        classOf[NoSuchFileException],
        FileChannel.open(
          f,
          StandardOpenOption.READ,
          StandardOpenOption.CREATE_NEW
        )
      )
      assertFalse("file was created", Files.exists(f))
    }
  }

  @Test def truncateExistingIsIgnoredWhenNotWriting(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "0123456789".getBytes("UTF-8"))

      val channel = FileChannel.open(
        f,
        StandardOpenOption.READ,
        StandardOpenOption.TRUNCATE_EXISTING
      )
      try assertEquals("size", 10L, channel.size())
      finally channel.close()
    }
  }

  @Test def openMissingFileWithoutCreateThrowsNoSuchFile(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      assertThrows(
        classOf[NoSuchFileException],
        FileChannel.open(f, StandardOpenOption.WRITE)
      )
      assertThrows(
        classOf[NoSuchFileException],
        FileChannel.open(
          dir.resolve("missing").resolve("f"),
          StandardOpenOption.WRITE,
          StandardOpenOption.CREATE
        )
      )
    }
  }

  @Test def createNewFailsOnExistingFile(): Unit = {
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "hello".getBytes("UTF-8"))
      assertThrows(
        classOf[FileAlreadyExistsException],
        FileChannel.open(
          f,
          StandardOpenOption.WRITE,
          StandardOpenOption.CREATE_NEW
        )
      )
      assertEquals("content", "hello", new String(Files.readAllBytes(f)))
    }
  }

  @Test def createAppliesPermissionAttributes(): Unit = {
    assumeFalse("POSIX permissions", Platform.isWindows)
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      val perms = PosixFilePermissions.fromString("rw-------")
      val options = new java.util.HashSet[StandardOpenOption]()
      options.add(StandardOpenOption.WRITE)
      options.add(StandardOpenOption.CREATE_NEW)
      FileChannel
        .open(f, options, PosixFilePermissions.asFileAttribute(perms))
        .close()
      assertEquals("permissions", perms, Files.getPosixFilePermissions(f))
    }
  }

  // Issue #5260
  @Test def canWriteToFileWithoutReadPermission(): Unit = {
    assumeFalse("POSIX permissions", Platform.isWindows)
    withTemporaryDirectory { dir =>
      val f = dir.resolve("f")
      Files.write(f, "x".getBytes("UTF-8"))
      Files.setPosixFilePermissions(
        f,
        PosixFilePermissions.fromString("-w-------")
      )
      try {
        assumeFalse("file is still readable", Files.isReadable(f))

        Files.write(f, "nio".getBytes("UTF-8"))
        Files.write(f, "!".getBytes("UTF-8"), StandardOpenOption.APPEND)
        val writer = Files.newBufferedWriter(f, StandardOpenOption.APPEND)
        try writer.write("?")
        finally writer.close()
      } finally
        Files.setPosixFilePermissions(
          f,
          PosixFilePermissions.fromString("rw-------")
        )

      assertEquals("content", "nio!?", new String(Files.readAllBytes(f)))
    }
  }

  private def readWrittenToFifo(dir: Path)(write: Path => Unit): String = {
    val fifo = dir.resolve("fifo")
    if (!Files.exists(fifo)) {
      val mkfifo = new ProcessBuilder("mkfifo", fifo.toString()).start()
      assertTrue("mkfifo timed out", mkfifo.waitFor(10, TimeUnit.SECONDS))
      assertEquals("mkfifo exit code", 0, mkfifo.exitValue())
    }

    val reader = new ProcessBuilder("cat", fifo.toString()).start()
    try {
      write(fifo)
      assertTrue("reader timed out", reader.waitFor(10, TimeUnit.SECONDS))
      val in = reader.getInputStream()
      val out = new java.io.ByteArrayOutputStream()
      val buf = new Array[Byte](64)
      var n = in.read(buf)
      while (n != -1) {
        out.write(buf, 0, n)
        n = in.read(buf)
      }
      new String(out.toByteArray(), StandardCharsets.UTF_8)
    } finally reader.destroyForcibly()
  }

  // Issue #5260
  @Test def canWriteToFifoThroughFiles(): Unit = {
    assumeFalse("FIFOs", Platform.isWindows)
    assumeSupportsSubprocesses() // mkfifo
    withTemporaryDirectory { dir =>
      assertEquals(
        "Files.write",
        "w1",
        readWrittenToFifo(dir)(Files.write(_, "w1".getBytes("UTF-8")))
      )
      assertEquals(
        "Files.write APPEND",
        "w2",
        readWrittenToFifo(dir)(
          Files.write(
            _,
            "w2".getBytes("UTF-8"),
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND
          )
        )
      )
      assertEquals(
        "Files.newBufferedWriter",
        "w3",
        readWrittenToFifo(dir) { fifo =>
          val writer = Files.newBufferedWriter(fifo)
          try writer.write("w3")
          finally writer.close()
        }
      )
      assertEquals(
        "FileChannel APPEND position",
        "w4",
        readWrittenToFifo(dir) { fifo =>
          val channel = FileChannel.open(fifo, StandardOpenOption.APPEND)
          try {
            assertEquals("position", 0L, channel.position())
            channel.write(ByteBuffer.wrap("w4".getBytes("UTF-8")))
          } finally channel.close()
        }
      )
    }
  }

  @Test def createTruncateOverwritesHiddenFileOnWindows(): Unit = {
    assumeTrue("Windows hidden files", Platform.isWindows)
    withTemporaryDirectory { dir =>
      val path = dir.resolve("hidden")
      Files.write(path, "0123456789".getBytes("UTF-8"))
      Files.setAttribute(path, "dos:hidden", java.lang.Boolean.TRUE)
      val channel = FileChannel.open(
        path,
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE,
        StandardOpenOption.TRUNCATE_EXISTING
      )
      try channel.write(ByteBuffer.wrap("ab".getBytes("UTF-8")))
      finally channel.close()
      assertEquals("ab", new String(Files.readAllBytes(path), "UTF-8"))
    }
  }

  @Test def noFollowLinksDoesNotTruncateLinkTarget(): Unit = {
    withTemporaryDirectory { dir =>
      val target = dir.resolve("target")
      val link = dir.resolve("link")
      Files.write(target, "0123456789".getBytes("UTF-8"))
      val linked =
        try { Files.createSymbolicLink(link, target); true }
        catch {
          // Scala Native on Windows without the privilege
          case _: java.io.IOException | _: UnsupportedOperationException |
              _: SecurityException =>
            false
        }
      assumeTrue("symbolic links supported", linked)

      assertThrows(
        classOf[java.io.IOException],
        FileChannel.open(
          link,
          StandardOpenOption.WRITE,
          StandardOpenOption.TRUNCATE_EXISTING,
          LinkOption.NOFOLLOW_LINKS
        )
      )
      assertEquals("target size", 10L, Files.size(target))
    }
  }

  @Test def closedChannelThrowsClosedChannelException(): Unit = {
    withTemporaryDirectory { dir =>
      val path = dir.resolve("f")
      Files.write(path, "0123456789".getBytes("UTF-8"))
      val other = FileChannel.open(path, StandardOpenOption.READ)
      try {
        val channel = FileChannel.open(path, StandardOpenOption.READ)
        channel.close()
        assertThrows(classOf[ClosedChannelException], channel.position())
        assertThrows(classOf[ClosedChannelException], channel.position(-1L))
        assertThrows(classOf[ClosedChannelException], channel.size())
        assertThrows(classOf[ClosedChannelException], channel.force(true))
        assertThrows(classOf[ClosedChannelException], channel.truncate(-1L))
        assertThrows(
          classOf[ClosedChannelException],
          channel.transferTo(100L, 5L, other)
        )
        assertThrows(
          classOf[ClosedChannelException],
          channel.transferFrom(other, 100L, 5L)
        )
      } finally other.close()
    }
  }

  @Test def positionRejectsNegativeValue(): Unit = {
    withTemporaryDirectory { dir =>
      val path = dir.resolve("f")
      Files.write(path, "0123456789".getBytes("UTF-8"))
      val channel = FileChannel.open(path, StandardOpenOption.READ)
      try
        assertThrows(classOf[IllegalArgumentException], channel.position(-1L))
      finally channel.close()
    }
  }

  // 32-bit targets must not truncate offsets to 32 bits.
  @Test def offsetsPastFourGiB(): Unit = {
    // Needs a sparse file.
    assumeFalse("Windows does not create sparse files", Platform.isWindows)
    withTemporaryDirectory { dir =>
      val path = dir.resolve("f")
      val channel = FileChannel.open(
        path,
        StandardOpenOption.CREATE,
        StandardOpenOption.READ,
        StandardOpenOption.WRITE
      )
      try {
        val far = 5L << 30
        channel.position(far)
        assertEquals("position", far, channel.position())
        try channel.write(ByteBuffer.wrap(Array[Byte](1)))
        catch {
          // e.g. NetBSD tmpfs counts sparse files at full size
          case e: java.io.IOException
              if String.valueOf(e.getMessage).contains("No space left") =>
            assumeTrue("no space for a 5 GiB sparse file", false)
        }
        assertEquals("size after write", far + 1, channel.size())
        channel.truncate(far - 1)
        assertEquals("size after truncate", far - 1, channel.size())
        assertEquals("position after truncate", far - 1, channel.position())
      } finally channel.close()
    }
  }

  @Test def forceWorksOnReadAndWriteChannels(): Unit = {
    withTemporaryDirectory { dir =>
      val path = dir.resolve("f")
      Files.write(path, "0123456789".getBytes("UTF-8"))
      val ro = FileChannel.open(path, StandardOpenOption.READ)
      try {
        ro.force(true)
        ro.force(false)
      } finally ro.close()
      val wo = FileChannel.open(path, StandardOpenOption.WRITE)
      try {
        wo.write(ByteBuffer.wrap("ab".getBytes("UTF-8")))
        wo.force(true)
        wo.force(false)
      } finally wo.close()
    }
  }

  @Test def transferFromRequiresWritableChannel(): Unit = {
    withTemporaryDirectory { dir =>
      val path = dir.resolve("f")
      Files.write(path, "0123456789".getBytes("UTF-8"))
      val src = FileChannel.open(path, StandardOpenOption.READ)
      try {
        val ro = FileChannel.open(path, StandardOpenOption.READ)
        try
          assertThrows(
            classOf[NonWritableChannelException],
            ro.transferFrom(src, 0L, 5L)
          )
        finally ro.close()
      } finally src.close()
    }
  }

  /* Runs body(i) on nThreads threads started together, waiting at most
   * 60 seconds, and rethrows the first failure.
   */
  private def runConcurrently(nThreads: Int)(body: Int => Unit): Unit = {
    assumeMultithreadingIsEnabled()
    val start = new CountDownLatch(1)
    val done = new CountDownLatch(nThreads)
    val failures = new ConcurrentLinkedQueue[Throwable]()
    val threads = Array.tabulate(nThreads) { i =>
      val t = new Thread(new Runnable {
        def run(): Unit =
          try {
            start.await()
            body(i)
          } catch { case e: Throwable => failures.add(e) }
          finally done.countDown()
      })
      t.setDaemon(true)
      t.start()
      t
    }
    start.countDown()
    if (!done.await(60, TimeUnit.SECONDS)) {
      threads.foreach(_.interrupt())
      fail("threads timed out")
    }
    if (!failures.isEmpty()) throw failures.peek()
  }

  @Test def concurrentRelativeWritesDoNotOverlap(): Unit = {
    withTemporaryDirectory { dir =>
      val path = dir.resolve("f")
      val nThreads = 8
      val nRecords = 200
      val channel = FileChannel.open(
        path,
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE
      )
      try
        runConcurrently(nThreads) { t =>
          for (r <- 0 until nRecords) {
            val record = f"T$t%02dR$r%04d\n".getBytes("UTF-8")
            channel.write(ByteBuffer.wrap(record))
          }
        }
      finally channel.close()

      val records = new String(Files.readAllBytes(path), "UTF-8").split("\n")
      assertEquals("record count", nThreads * nRecords, records.length)
      assertEquals(
        "distinct records",
        nThreads * nRecords,
        records.toSet.size
      )
      records.foreach { r =>
        assertTrue(s"malformed record: $r", r.matches("T\\d{2}R\\d{4}"))
      }
    }
  }

  @Test def concurrentRelativeReadsReadEachRecordOnce(): Unit = {
    withTemporaryDirectory { dir =>
      val path = dir.resolve("f")
      val nRecords = 4000
      val data = ByteBuffer.allocate(nRecords * 8)
      for (i <- 0 until nRecords) data.putLong(i.toLong)
      Files.write(path, data.array())

      val seen = new ConcurrentLinkedQueue[java.lang.Long]()
      val channel = FileChannel.open(path, StandardOpenOption.READ)
      try
        runConcurrently(8) { _ =>
          val buf = ByteBuffer.allocate(8)
          var n = channel.read(buf)
          while (n != -1) {
            assertEquals("bytes read", 8, n)
            buf.flip()
            seen.add(buf.getLong())
            buf.clear()
            n = channel.read(buf)
          }
        }
      finally channel.close()

      assertEquals("records read", nRecords, seen.size())
      val values = new java.util.HashSet[java.lang.Long](seen)
      assertEquals("distinct records read", nRecords, values.size())
    }
  }

  @Test def truncateWhileWritingLeavesNoHoles(): Unit = {
    withTemporaryDirectory { dir =>
      val path = dir.resolve("f")
      val channel = FileChannel.open(
        path,
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE
      )
      val record = Array.fill[Byte](16)('x'.toByte)
      try
        runConcurrently(4) { t =>
          for (_ <- 0 until 300) {
            if (t == 0) channel.truncate(0)
            else channel.write(ByteBuffer.wrap(record))
          }
        }
      finally channel.close()

      val bytes = Files.readAllBytes(path)
      assertEquals("whole records", 0, bytes.length % 16)
      assertFalse("zero-filled hole", bytes.contains(0.toByte))
    }
  }

  @Test def transferFromDoesNotMovePosition(): Unit = {
    withTemporaryDirectory { dir =>
      val path = dir.resolve("f")
      Files.write(path, "0123456789".getBytes("UTF-8"))
      val channel = FileChannel.open(
        path,
        StandardOpenOption.READ,
        StandardOpenOption.WRITE
      )
      try {
        channel.position(5)
        // Records the channel position seen while the transfer runs.
        var positionsSeen = List.empty[Long]
        val src = new ReadableByteChannel {
          private var remaining = 3
          def read(dst: ByteBuffer): Int =
            if (remaining == 0) -1
            else {
              positionsSeen ::= channel.position()
              dst.put('x'.toByte)
              remaining -= 1
              1
            }
          def isOpen(): Boolean = true
          def close(): Unit = ()
        }
        assertEquals("transferred", 3L, channel.transferFrom(src, 1L, 3L))
        assertEquals(
          "positions during transfer",
          List(5L, 5L, 5L),
          positionsSeen
        )
        assertEquals("position after transfer", 5L, channel.position())
      } finally channel.close()
      assertEquals("0xxx456789", new String(Files.readAllBytes(path), "UTF-8"))
    }
  }
}
