package scala.scalanative
package checker

import scala.collection.concurrent.TrieMap
import scala.concurrent._
import scala.concurrent.duration._

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.BuildThreads.Implicits.global
import scala.scalanative.linker.{Method, ReachabilityAnalysis}

/** Rules of the NIR checker for vectors, on methods built by hand. */
class VectorCheckTest extends LinkerSpec {
  import nir.{Type, Val}

  private implicit val pos: nir.SourcePosition = nir.SourcePosition.NoPosition
  private implicit val scopeId: nir.ScopeId = nir.ScopeId.TopLevel

  private val Int32x4 = Type.Vector(Type.Int, 4)
  private val Int64x2 = Type.Vector(Type.Long, 2)
  private val Float32x4 = Type.Vector(Type.Float, 4)
  private val Bool4 = Type.Vector(Type.Bool, 4)

  private val ints = Val.Zero(Int32x4)
  private val floats = Val.Zero(Float32x4)
  private val bools = Val.Zero(Bool4)

  private def errors(
      op: nir.Op
  )(implicit analysis: ReachabilityAnalysis.Result): Seq[String] = {
    implicit val fresh: nir.Fresh = nir.Fresh()
    val buf = new nir.InstructionBuilder()
    buf.label(fresh())
    buf.let(op, nir.Next.None)
    buf.ret(Val.Unit)
    val template = analysis.infos.values.collectFirst {
      case m: Method if m.isConcrete => m
    }.get
    val method = new Method(
      nir.Attrs.None,
      template.owner,
      template.name,
      Type.Function(Nil, Type.Unit),
      buf.toSeq.toArray,
      template.debugInfo
    )
    Await.result(new Check(TrieMap.empty).run(Seq(method)), 1.minute).map(_.msg)
  }

  private def check(f: ReachabilityAnalysis.Result => Unit): Unit =
    link(
      "Main",
      "object Main { def main(args: Array[String]): Unit = () }"
    ) { case (_, analysis) => f(analysis) }

  @Test def acceptsVectors(): Unit = check { implicit analysis =>
    import nir._
    for (op <- Seq(
          Op.Bin(Bin.Iadd, Int32x4, ints, ints),
          Op.Bin(Bin.Fmul, Float32x4, floats, floats),
          Op.Bin(Bin.Xor, Bool4, bools, bools),
          Op.Bin(Bin.Shl, Int32x4, ints, ints),
          Op.Comp(Comp.Slt, Int32x4, ints, ints),
          Op.Comp(Comp.Feq, Float32x4, floats, floats),
          Op.Conv(Conv.Sext, Int32x4, bools),
          Op.Conv(Conv.Sitofp, Float32x4, ints),
          Op.Conv(Conv.Fptosi, Int32x4, floats),
          Op.Conv(Conv.Trunc, Type.Vector(Type.Short, 4), ints),
          Op.Conv(Conv.Bitcast, Int64x2, ints),
          Op.Conv(Conv.Bitcast, Type.Int128, ints),
          Op.Conv(Conv.Bitcast, Type.Byte, Val.Zero(Type.Vector(Type.Bool, 8))),
          Op.Conv(Conv.Sext, Type.Short, Val.True),
          Op.VectorExtract(ints, Val.Int(3)),
          Op.VectorInsert(ints, Val.Int(1), Val.Int(0)),
          Op.VectorShuffle(ints, ints, Seq(0, 7)),
          Op.Load(Int32x4, Val.Null, alignment = Some(1)),
          Op.Store(Int32x4, Val.Null, ints, alignment = Some(16)),
          Op.Stackalloc(Int32x4, Val.Size(1)),
          Op.Stackalloc(
            Type.StructValue(Seq(Type.ArrayValue(Int32x4, 2), Type.Byte)),
            Val.Size(1)
          )
        ))
      assertEquals(op.show, Nil, errors(op).toList)
  }

  @Test def rejectsInvalidOperations(): Unit = check { implicit analysis =>
    import nir._
    for (op <- Seq(
          Op.Bin(Bin.Iadd, Float32x4, floats, floats),
          Op.Bin(Bin.Fadd, Int32x4, ints, ints),
          Op.Bin(Bin.Iadd, Int32x4, ints, Val.Int(1)),
          Op.Bin(Bin.Sdiv, Int32x4, ints, ints),
          Op.Comp(Comp.Slt, Int32x4, ints, floats),
          Op.Conv(Conv.Sext, Int64x2, ints),
          Op.Conv(Conv.Sitofp, Type.Float, ints),
          Op.Conv(Conv.Fpext, Type.Vector(Type.Double, 4), ints),
          Op.Conv(Conv.Bitcast, Type.Long, ints),
          Op.Conv(Conv.Bitcast, Type.Int, bools),
          Op.VectorExtract(ints, Val.Int(4)),
          Op.VectorExtract(ints, Val.Long(0)),
          Op.VectorExtract(Val.Int(1), Val.Int(0)),
          Op.VectorInsert(ints, Val.Long(1), Val.Int(0)),
          Op.VectorShuffle(ints, floats, Seq(0, 1)),
          Op.VectorShuffle(ints, ints, Seq(0, 8)),
          Op.VectorShuffle(ints, ints, Seq(0, 1, 2)),
          Op.Load(Bool4, Val.Null),
          Op.Load(Type.StructValue(Seq(Bool4, Type.Byte)), Val.Null),
          Op.Stackalloc(Type.ArrayValue(Bool4, 2), Val.Size(1)),
          Op.Load(Type.Vector(Type.Ptr, 2), Val.Null),
          Op.Load(Int32x4, Val.Null, alignment = Some(3)),
          Op.Load(Int32x4, Val.Null, Some(MemoryOrder.Unordered)),
          Op.Store(Int32x4, Val.Null, ints, Some(MemoryOrder.SeqCst))
        ))
      assertNotEquals(op.show, Nil, errors(op).toList)
  }
}
