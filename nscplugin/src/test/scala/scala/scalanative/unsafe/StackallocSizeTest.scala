package scala.scalanative.unsafe

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.buildinfo.ScalaNativeBuildInfo.scalaVersion
import scala.scalanative.linker._
import scala.scalanative.nir._

class StackallocSizeTest {
  // Scala 2 macros bind the number of elements to a local value
  private val isScala3 = scalaVersion.startsWith("3.")

  private class MethodBody(definition: Defn.Define) {
    val insts = definition.insts

    private val definitions = insts.collect {
      case Inst.Let(id, op, _) => id -> op
    }.toMap

    private def definitionOf(value: Val): Option[Op] = value match {
      case Val.Local(id, _) => definitions.get(id)
      case _                => None
    }

    private def calleeName(callee: Val): Option[String] = {
      val sig = callee match {
        case Val.Global(Global.Member(_, sig), _) => Some(sig)
        case _                                    =>
          definitionOf(callee).collect { case Op.Method(_, sig) => sig }
      }
      sig.flatMap(methodName(_))
    }

    private def origin(value: Val): Val = definitionOf(value) match {
      case Some(Op.Copy(v))       => origin(v)
      case Some(Op.Conv(_, _, v)) => origin(v)
      case Some(Op.Unbox(_, v))   => origin(v)
      case Some(Op.Call(_, callee, args))
          if calleeName(callee).contains("toRawSize") =>
        origin(args.last)
      case _ => value
    }

    private val rawSize: Val = {
      val sizes = insts.collect {
        case Inst.Let(_, Op.Stackalloc(_, size), _) => size
      }
      assertEquals(definition.show, 1, sizes.size)
      sizes.head
    }

    val size: Val = origin(rawSize)

    val sizeConversions: Seq[Conv] = {
      def loop(value: Val): List[Conv] = definitionOf(value) match {
        case Some(Op.Copy(v))          => loop(v)
        case Some(Op.Conv(conv, _, v)) => conv :: loop(v)
        case _                         => Nil
      }
      loop(rawSize)
    }

    def sizeIsResultOf(method: String): Boolean = definitionOf(size).exists {
      case Op.Call(_, callee, _) => calleeName(callee).contains(method)
      case _                     => false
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
    )(defns => fn(name => new MethodBody(findMethod(defns, name))))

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
      |""".stripMargin
  ) { method =>
    Seq("intTimesSizeOf", "intTimesAlignmentOf").foreach { name =>
      val body = method(name)
      assertEquals(body.show, Nil, unresolvedLayoutIntrinsics(body.insts))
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
    if (isScala3)
      Seq("ubyte", "ushort", "uint", "convertedByte", "convertedInt").foreach(
        assertZeroExtended(_)
      )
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
    if (isScala3) assertConstantSize("convertedLiteral", 4)
  }

  @Test def keepsNarrowingConversions(): Unit = compileMethods(
    """  import scala.scalanative.runtime.{Intrinsics, RawPtr, RawSize}
      |  def narrowed(n: RawSize): RawPtr = Intrinsics.stackalloc[Byte](
      |    Intrinsics.castIntToRawSize(Intrinsics.castRawSizeToInt(n))
      |  )
      |""".stripMargin
  ) { method =>
    val body = method("narrowed")
    assertEquals(
      body.show,
      Seq(Conv.SSizeCast, Conv.SSizeCast),
      body.sizeConversions
    )
  }
}
