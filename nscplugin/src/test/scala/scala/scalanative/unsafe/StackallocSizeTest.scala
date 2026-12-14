package scala.scalanative.unsafe

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.buildinfo.ScalaNativeBuildInfo.scalaVersion
import scala.scalanative.linker.compileAndLoad
import scala.scalanative.nir._

class StackallocSizeTest {
  private val isScala3 = scalaVersion.startsWith("3.")

  private class MethodBody(definition: Defn.Define) {
    private val definitions = definition.insts.collect {
      case Inst.Let(id, op, _) => id -> op
    }.toMap

    private def methodName(callee: Val): Option[String] = {
      val sig = callee match {
        case Val.Global(Global.Member(_, sig), _) => Some(sig)
        case Val.Local(id, _)                     =>
          definitions.get(id).collect { case Op.Method(_, sig) => sig }
        case _ => None
      }
      sig.map(_.unmangled).collect { case Sig.Method(name, _, _) => name }
    }

    private def origin(value: Val): Val = value match {
      case Val.Local(id, _) =>
        definitions.get(id) match {
          case Some(Op.Copy(v))       => origin(v)
          case Some(Op.Conv(_, _, v)) => origin(v)
          case Some(Op.Unbox(_, v))   => origin(v)
          case Some(Op.Call(_, callee, args))
              if methodName(callee).contains("toRawSize") =>
            origin(args.last)
          case _ => value
        }
      case _ => value
    }

    private val rawSize: Val = {
      val sizes = definition.insts.collect {
        case Inst.Let(_, Op.Stackalloc(_, size), _) => size
      }
      assertEquals(definition.show, 1, sizes.size)
      sizes.head
    }

    val size: Val = origin(rawSize)

    val sizeConversions: Seq[Conv] = {
      def loop(value: Val): List[Conv] = value match {
        case Val.Local(id, _) =>
          definitions.get(id) match {
            case Some(Op.Copy(v))          => loop(v)
            case Some(Op.Conv(conv, _, v)) => conv :: loop(v)
            case _                         => Nil
          }
        case _ => Nil
      }
      loop(rawSize)
    }

    def sizeIsResultOf(method: String): Boolean = size match {
      case Val.Local(id, _) =>
        definitions.get(id).exists {
          case Op.Call(_, callee, _) => methodName(callee).contains(method)
          case _                     => false
        }
      case _ => false
    }

    def calls(method: String): Boolean = definition.insts.exists {
      case Inst.Let(_, Op.Call(_, callee, _), _) =>
        methodName(callee).contains(method)
      case _ => false
    }

    def show: String = definition.show
  }

  private def compileMethods(body: String)(fn: (String => MethodBody) => Unit) =
    compileAndLoad(
      "Test.scala" ->
        s"""import scala.scalanative.unsafe._
           |import scala.scalanative.unsigned._
           |
           |object Test {
           |$body
           |}
           |""".stripMargin
    ) { defns =>
      fn { name =>
        val matches = defns.collect {
          case defn @ Defn.Define(
                _,
                Global.Member(Global.Top("Test$"), sig),
                _,
                _,
                _
              ) if (sig.unmangled match {
                case Sig.Method(`name`, _, _) => true
                case _                        => false
              }) =>
            defn
        }
        assertEquals(s"Expected one Test.$name definition", 1, matches.size)
        new MethodBody(matches.head)
      }
    }

  // Issue #5699
  @Test def keepsOperationsOnConvertedSizes(): Unit = compileMethods(
    """  def usizeTimesConverted(n: USize): Ptr[Byte] = stackalloc[Byte](n * 2.toUSize)
      |  def usizeTimesSizeof(n: USize): Ptr[Byte] = stackalloc[Byte](n * sizeof[Long])
      |  def usizePlusConverted(n: USize): Ptr[Long] = stackalloc[Long](n + 2.toUSize)
      |""".stripMargin
  ) { method =>
    def assertSizeIsResultOf(name: String, operator: String): Unit = {
      val body = method(name)
      assertTrue(
        s"Size of stackalloc in $name should be a result of $operator, got ${body.size.show} in:\n${body.show}",
        body.sizeIsResultOf(operator)
      )
    }
    assertSizeIsResultOf("usizeTimesConverted", "$times")
    assertSizeIsResultOf("usizeTimesSizeof", "$times")
    assertSizeIsResultOf("usizePlusConverted", "$plus")
  }

  @Test def resolvesLayoutIntrinsicsInSize(): Unit = compileMethods(
    """  def intTimesSizeOf(n: Int): Ptr[Byte] = stackalloc[Byte](n * sizeOf[Long])
      |  def intTimesAlignmentOf(n: Int): Ptr[Byte] = stackalloc[Byte](n * alignmentOf[Long])
      |  def usizeTimesSizeof(n: USize): Ptr[Byte] = stackalloc[Byte](n * sizeof[Long])
      |""".stripMargin
  ) { method =>
    Seq("intTimesSizeOf", "intTimesAlignmentOf", "usizeTimesSizeof").foreach {
      name =>
        val body = method(name)
        assertFalse(
          body.show,
          body.calls("sizeOf") || body.calls("alignmentOf")
        )
    }
  }

  @Test def zeroExtendsUnsignedSizes(): Unit = compileMethods(
    """  import scala.scalanative.runtime.{Intrinsics, RawPtr, toRawSize}
      |  def ubyte(n: UByte): Ptr[Byte] = stackalloc[Byte](n)
      |  def ushort(n: UShort): Ptr[Byte] = stackalloc[Byte](n)
      |  def uint(n: UInt): Ptr[Byte] = stackalloc[Byte](n)
      |  def convertedByte(n: Byte): Ptr[Byte] = stackalloc[Byte](n.toUByte)
      |  def convertedInt(n: Int): Ptr[Byte] = stackalloc[Byte](n.toUSize)
      |  def rawUByte(n: UByte): RawPtr = Intrinsics.stackalloc[Byte](toRawSize(n))
      |  def rawUShort(n: UShort): RawPtr = Intrinsics.stackalloc[Byte](toRawSize(n))
      |  def rawUInt(n: UInt): RawPtr = Intrinsics.stackalloc[Byte](toRawSize(n))
      |  def rawInt(n: Int): RawPtr = Intrinsics.stackalloc[Byte](Intrinsics.castIntToRawSizeUnsigned(n))
      |""".stripMargin
  ) { method =>
    def assertZeroExtended(name: String): Unit = {
      val body = method(name)
      assertEquals(body.show, Seq(Conv.ZSizeCast), body.sizeConversions)
    }
    // Scala 2 macros bind the number of elements to a local value
    Seq("ubyte", "ushort", "uint", "convertedByte", "convertedInt").foreach {
      name =>
        if (isScala3) assertZeroExtended(name)
        else assertEquals(Nil, method(name).sizeConversions)
    }
    Seq("rawUByte", "rawUShort", "rawUInt", "rawInt").foreach(
      assertZeroExtended(_)
    )
  }

  @Test def stripsConversionsOfConstantSizes(): Unit = compileMethods(
    """  def intLiteral: Ptr[Byte] = stackalloc[Byte](16)
      |  def convertedLiteral: Ptr[Byte] = stackalloc[Byte](4.toUSize)
      |""".stripMargin
  ) { method =>
    def assertConstantSize(name: String, expected: Int): Unit = {
      val body = method(name)
      assertEquals(body.show, Val.Size(expected), body.size)
    }
    assertConstantSize("intLiteral", 16)
    // Scala 2 macros bind the number of elements to a local value
    if (isScala3) assertConstantSize("convertedLiteral", 4)
  }
}
