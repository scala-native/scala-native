package scala.scalanative.runtime

import java.nio.file.{Files, Paths}
import java.nio.{ByteBuffer, ByteOrder}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo

class BacktraceTest {

  private val debugSections = Seq(".debug_info", ".debug_abbrev", ".debug_str")

  /** A PE file with valid headers, whose sections all refer to `data` */
  private def peFile(
      data: scala.Array[Byte],
      sectionSize: Int,
      sectionNames: Seq[String] = debugSections
  ): String = {
    val sections = 200
    val strings = 320
    val dataStart = 512
    val image = ByteBuffer
      .allocate(dataStart + data.length)
      .order(ByteOrder.LITTLE_ENDIAN)
    image.putShort(0, 0x5a4d.toShort)
    image.putInt(0x3c, 64)
    image.putInt(64, 0x4550)
    image.putShort(70, sectionNames.length.toShort) // number of sections
    image.putInt(76, strings) // symbol table, without symbols
    image.putShort(84, 112.toShort) // size of the optional header
    image.putShort(88, 0x20b.toShort)

    var name = 4
    sectionNames.zipWithIndex.foreach {
      case (sectionName, idx) =>
        val header = sections + idx * 40
        s"/$name".getBytes().zipWithIndex.foreach {
          case (byte, i) => image.put(header + i, byte)
        }
        image.putInt(header + 8, sectionSize)
        image.putInt(header + 16, sectionSize)
        image.putInt(header + 20, dataStart)
        sectionName.getBytes().foreach { byte =>
          image.put(strings + name, byte)
          name += 1
        }
        name += 1
    }
    data.indices.foreach(i => image.put(dataStart + i, data(i)))

    val path = Files.createTempFile("backtrace", ".exe")
    path.toFile.deleteOnExit()
    Files.write(path, image.array())
    path.toString
  }

  @Test def ignoresUnreadableDebugInfo(): Unit = {
    assumeFalse("Reads only Mach-O", LinktimeInfo.isApple)
    val damaged = scala.Array.fill[Byte](64)(0x7f)
    assertTrue(
      "no units",
      Backtrace.loadDebugInfo(peFile(damaged, sectionSize = 0)).isDefined
    )
    Seq(
      "damaged" -> peFile(damaged, sectionSize = 64),
      "truncated" -> peFile(damaged, sectionSize = 1024)
    ).foreach {
      case (name, file) =>
        val info = Backtrace.loadDebugInfo(file)
        assertEquals(name, None, info.flatMap(i => Option(i.positionOf(0L))))
    }
  }

  @Test def ignoresUnreadableExecutable(): Unit = {
    val headerOnly = Files.createTempFile("backtrace", ".exe")
    Files.write(headerOnly, "MZ??".getBytes())
    val stripped = peFile(scala.Array.empty, 0, Seq(".text_section"))
    Seq(headerOnly.toString, stripped, "does-not-exist", null).foreach { file =>
      assertEquals(file, None, Backtrace.loadDebugInfo(file))
    }
    // Fails on Windows while a file is open
    Seq(headerOnly, Paths.get(stripped)).foreach(Files.delete(_))
  }
}
