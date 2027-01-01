package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit._

import scala.scalanative.OptimizerSpec
import scala.scalanative.build.Mode

/** Conversions of constants are evaluated, or stay in the code when they can't
 *  be. They never leave a method unoptimized.
 */
class ConstantConversionsTest extends OptimizerSpec {

  /** Optimizes methods defined by their names and bodies. */
  private def optimizeMethods(methods: (String, String)*)(
      check: (String => nir.Defn.Define) => Unit
  ): Unit = {
    val definitions = methods.map {
      case (name, body) => s"  @noinline def $name() = $body"
    }
    val calls = methods.map { case (name, _) => s"    $name()" }
    val source =
      s"""|import scala.scalanative.runtime.Intrinsics._
          |import scala.scalanative.runtime.RawPtr
          |import scala.scalanative.unsigned._
          |object Test {
          |${definitions.mkString("\n")}
          |  @inline def pointer(address: Long): RawPtr = castLongToRawPtr(address)
          |  def main(args: Array[String]): Unit = {
          |${calls.mkString("\n")}
          |  }
          |}
          |""".stripMargin
    val sources = Map("Test.scala" -> source)
    optimize("Test", sources, _.withMode(Mode.releaseFull)) {
      case (_, result) =>
        val unoptimized = result.defns.collect {
          case defn: nir.Defn.Define
              if defn.attrs.opt.isInstanceOf[nir.Attr.BailOpt] =>
            s"${defn.name.show}: ${defn.attrs.opt.show}"
        }
        assertEquals(Seq.empty, unoptimized)
        check(optimizedMethod(result.defns, "Test$", _))
    }
  }

  private def assertEvaluated(
      methods: ((String, String), nir.Val)*
  ): Unit =
    optimizeMethods(methods.map(_._1): _*) { method =>
      methods.foreach {
        case ((name, _), expected) =>
          val defn = method(name)
          assertEquals(defn.show, Seq(expected), returned(defn))
      }
    }

  @Test def unsignedBytesToIntegers(): Unit = assertEvaluated(
    ("intOfMinusOne", "byteToUInt(-1)") -> nir.Val.Int(255),
    ("intOfMin", "byteToUInt(-128)") -> nir.Val.Int(128),
    ("intOfMax", "byteToUInt(127)") -> nir.Val.Int(127),
    ("longOfMinusOne", "byteToULong(-1)") -> nir.Val.Long(255L),
    ("longOfMin", "byteToULong(-128)") -> nir.Val.Long(128L),
    ("longOfMax", "byteToULong(127)") -> nir.Val.Long(127L),
    ("uint", "(-2).toByte.toUInt.toInt") -> nir.Val.Int(254),
    ("ulong", "(-2).toByte.toULong.toLong") -> nir.Val.Long(254L)
  )

  @Test def unsignedIntsToFloatingPoint(): Unit = assertEvaluated(
    ("floatOfOne", "uintToFloat(1)") -> nir.Val.Float(1.0f),
    ("floatOfMinusOne", "uintToFloat(-1)") ->
      nir.Val.Float(4294967296.0f),
    ("floatOfMin", "uintToFloat(Int.MinValue)") ->
      nir.Val.Float(2147483648.0f),
    // Halfway between two floats, and just above
    ("floatOfTie", "uintToFloat(0x80000080)") ->
      nir.Val.Float(2147483648.0f),
    ("floatAboveTie", "uintToFloat(0x80000081)") ->
      nir.Val.Float(2147483904.0f),
    ("doubleOfMinusOne", "uintToDouble(-1)") ->
      nir.Val.Double(4294967295.0),
    ("doubleOfMin", "uintToDouble(Int.MinValue)") ->
      nir.Val.Double(2147483648.0),
    ("uint", "(-2).toUInt.toDouble") -> nir.Val.Double(4294967294.0)
  )

  @Test def unsignedLongsToFloatingPoint(): Unit = assertEvaluated(
    ("floatOfOne", "ulongToFloat(1L)") -> nir.Val.Float(1.0f),
    ("floatOfMinusOne", "ulongToFloat(-1L)") ->
      nir.Val.Float(18446744073709551616.0f),
    ("floatOfMin", "ulongToFloat(Long.MinValue)") ->
      nir.Val.Float(9223372036854775808.0f),
    ("floatOfTie", "ulongToFloat(0x8000008000000000L)") ->
      nir.Val.Float(9223372036854775808.0f),
    // Rounded up only because of the lowest bit
    ("floatAboveTie", "ulongToFloat(0x8000008000000001L)") ->
      nir.Val.Float(9223373136366403584.0f),
    ("doubleOfMax", "ulongToDouble(Long.MaxValue)") ->
      nir.Val.Double(9223372036854775808.0),
    ("doubleOfMinusOne", "ulongToDouble(-1L)") ->
      nir.Val.Double(18446744073709551616.0),
    ("doubleOfMin", "ulongToDouble(Long.MinValue)") ->
      nir.Val.Double(9223372036854775808.0),
    ("doubleOfTie", "ulongToDouble(0x8000000000000400L)") ->
      nir.Val.Double(9223372036854775808.0),
    ("doubleAboveTie", "ulongToDouble(0x8000000000000401L)") ->
      nir.Val.Double(9223372036854777856.0),
    ("ulong", "(-1L).toULong.toDouble") ->
      nir.Val.Double(18446744073709551616.0)
  )

  @Test def conversionsThatCannotBeEvaluatedStay(): Unit =
    optimizeMethods(
      ("direct", "castLongToRawPtr(-1L)"),
      ("inlined", "pointer(16L)")
    ) { method =>
      Seq("direct" -> -1L, "inlined" -> 16L).foreach {
        case (name, address) =>
          val defn = method(name)
          val conversions = defn.insts.collect {
            case nir.Inst.Let(_, op: nir.Op.Conv, _) => op
          }
          val expected = nir.Op.Conv(
            nir.Conv.Inttoptr,
            nir.Type.Ptr,
            nir.Val.Long(address)
          )
          assertEquals(defn.show, Seq(expected), conversions)
      }
    }
}
