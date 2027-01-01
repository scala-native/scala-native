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

  /** Optimizes methods defined by their names, result types and bodies. */
  private def optimizeMethods(methods: (String, String, String)*)(
      check: (String => nir.Defn.Define) => Unit
  ): Unit = {
    val definitions = methods.map {
      case (name, ty, body) => s"  @noinline def $name(): $ty = $body"
    }
    val calls = methods.map { case (name, _, _) => s"    consume($name())" }
    val source =
      s"""|import scala.scalanative.runtime.Intrinsics._
          |import scala.scalanative.runtime.RawPtr
          |import scala.scalanative.unsigned._
          |object Test {
          |${definitions.mkString("\n")}
          |  @inline def pointer(address: Long): RawPtr = castLongToRawPtr(address)
          |  def consume(v: Int): Unit = println(v)
          |  def consume(v: Long): Unit = println(v)
          |  def consume(v: Float): Unit = println(v)
          |  def consume(v: Double): Unit = println(v)
          |  def consume(v: RawPtr): Unit = println(castRawPtrToLong(v))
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
      methods: ((String, String, String), nir.Val)*
  ): Unit =
    optimizeMethods(methods.map(_._1): _*) { method =>
      methods.foreach {
        case ((name, _, _), expected) =>
          val defn = method(name)
          assertEquals(defn.show, Seq(expected), returned(defn))
      }
    }

  private def conversions(defn: nir.Defn.Define): Seq[nir.Op.Conv] =
    defn.insts.collect { case nir.Inst.Let(_, op: nir.Op.Conv, _) => op }

  @Test def unsignedBytesToIntegers(): Unit = assertEvaluated(
    ("intOfMinusOne", "Int", "byteToUInt(-1)") -> nir.Val.Int(255),
    ("intOfMin", "Int", "byteToUInt(-128)") -> nir.Val.Int(128),
    ("intOfMax", "Int", "byteToUInt(127)") -> nir.Val.Int(127),
    ("longOfMinusOne", "Long", "byteToULong(-1)") -> nir.Val.Long(255L),
    ("longOfMin", "Long", "byteToULong(-128)") -> nir.Val.Long(128L),
    ("longOfMax", "Long", "byteToULong(127)") -> nir.Val.Long(127L),
    ("uint", "Int", "(-2).toByte.toUInt.toInt") -> nir.Val.Int(254),
    ("ulong", "Long", "(-2).toByte.toULong.toLong") -> nir.Val.Long(254L)
  )

  @Test def unsignedIntsToFloatingPoint(): Unit = assertEvaluated(
    ("floatOfOne", "Float", "uintToFloat(1)") -> nir.Val.Float(1.0f),
    ("floatOfMinusOne", "Float", "uintToFloat(-1)") ->
      nir.Val.Float(4294967296.0f),
    ("floatOfMin", "Float", "uintToFloat(Int.MinValue)") ->
      nir.Val.Float(2147483648.0f),
    // Halfway between two floats, and just above
    ("floatOfTie", "Float", "uintToFloat(0x80000080)") ->
      nir.Val.Float(2147483648.0f),
    ("floatAboveTie", "Float", "uintToFloat(0x80000081)") ->
      nir.Val.Float(2147483904.0f),
    ("doubleOfMinusOne", "Double", "uintToDouble(-1)") ->
      nir.Val.Double(4294967295.0),
    ("doubleOfMin", "Double", "uintToDouble(Int.MinValue)") ->
      nir.Val.Double(2147483648.0),
    ("uint", "Double", "(-2).toUInt.toDouble") -> nir.Val.Double(4294967294.0)
  )

  @Test def unsignedLongsToFloatingPoint(): Unit = assertEvaluated(
    ("floatOfOne", "Float", "ulongToFloat(1L)") -> nir.Val.Float(1.0f),
    ("floatOfMinusOne", "Float", "ulongToFloat(-1L)") ->
      nir.Val.Float(18446744073709551616.0f),
    ("floatOfMin", "Float", "ulongToFloat(Long.MinValue)") ->
      nir.Val.Float(9223372036854775808.0f),
    ("floatOfTie", "Float", "ulongToFloat(0x8000008000000000L)") ->
      nir.Val.Float(9223372036854775808.0f),
    // Rounded up only because of the lowest bit
    ("floatAboveTie", "Float", "ulongToFloat(0x8000008000000001L)") ->
      nir.Val.Float(9223373136366403584.0f),
    ("doubleOfMax", "Double", "ulongToDouble(Long.MaxValue)") ->
      nir.Val.Double(9223372036854775808.0),
    ("doubleOfMinusOne", "Double", "ulongToDouble(-1L)") ->
      nir.Val.Double(18446744073709551616.0),
    ("doubleOfMin", "Double", "ulongToDouble(Long.MinValue)") ->
      nir.Val.Double(9223372036854775808.0),
    ("doubleOfTie", "Double", "ulongToDouble(0x8000000000000400L)") ->
      nir.Val.Double(9223372036854775808.0),
    ("doubleAboveTie", "Double", "ulongToDouble(0x8000000000000401L)") ->
      nir.Val.Double(9223372036854777856.0),
    ("ulong", "Double", "(-1L).toULong.toDouble") ->
      nir.Val.Double(18446744073709551616.0)
  )

  @Test def conversionsThatCannotBeEvaluatedStay(): Unit =
    optimizeMethods(
      ("direct", "RawPtr", "castLongToRawPtr(-1L)"),
      ("inlined", "RawPtr", "pointer(16L)"),
      ("roundTrip", "Long", "castRawPtrToLong(pointer(16L))")
    ) { method =>
      def toPointer(address: Long) =
        nir.Op.Conv(nir.Conv.Inttoptr, nir.Type.Ptr, nir.Val.Long(address))
      def check(name: String, address: Long) = {
        val defn = method(name)
        assertEquals(defn.show, nir.Attr.DidOpt, defn.attrs.opt)
        assertEquals(
          defn.show,
          Some(toPointer(address)),
          conversions(defn).headOption
        )
      }
      check("direct", -1L)
      check("inlined", 16L)
      check("roundTrip", 16L)
    }
}
