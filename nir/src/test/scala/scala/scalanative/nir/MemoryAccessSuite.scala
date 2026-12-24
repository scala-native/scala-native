package scala.scalanative.nir

import java.nio.channels.Channels
import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.io.VirtualDirectory

class MemoryAccessSuite {
  private val accesses = Seq(
    MemoryAccess.Raw,
    MemoryAccess.Field,
    MemoryAccess.ArrayElement,
    MemoryAccess.ArrayLength
  )
  private val orders =
    Seq(None, Some(MemoryOrder.Unordered), Some(MemoryOrder.SeqCst))

  private val ptr = Val.Local(Local(1), Type.Ptr)
  private val ops: Seq[Op] = for {
    access <- accesses
    order <- orders
    op <- Seq(
      Op.Load(Type.Int, ptr, order, access),
      Op.Store(Type.Long, ptr, Val.Long(42L), order, access)
    )
  } yield op

  @Test def isNotSerialized(): Unit = {
    implicit val pos: SourcePosition = SourcePosition.NoPosition
    implicit val scope: ScopeId = ScopeId.TopLevel
    val insts = Inst.Label(Local(0), Seq(Val.Local(Local(1), Type.Ptr))) +:
      ops.zipWithIndex.map {
        case (op, i) => Inst.Let(Local(2 + i), op, Next.None): Inst
      } :+ Inst.Ret(Val.Unit)
    val name =
      Global.Top("Foo").member(Sig.Method("bar", Seq(Type.Ptr, Type.Unit)))
    val defn = Defn.Define(
      Attrs.None,
      name,
      Type.Function(Seq(Type.Ptr), Type.Unit),
      insts
    )

    val dir = Files.createTempDirectory("nir-memory-access")
    val file = dir.resolve("Foo.nir")
    try {
      val out = Files.newOutputStream(file)
      try serialization.serializeBinary(Seq(defn), Channels.newChannel(out))
      finally out.close()

      val Seq(read: Defn.Define) =
        serialization.deserializeBinary(
          VirtualDirectory.local(dir),
          file.getFileName
        ): @unchecked
      val readOps = read.insts.collect { case Inst.Let(_, op, _) => op }
      val rawOps = ops.map {
        case op: Op.Load  => op.copy(access = MemoryAccess.Raw)
        case op: Op.Store => op.copy(access = MemoryAccess.Raw)
        case op           => op
      }
      assertEquals(rawOps, readOps)
    } finally {
      Files.deleteIfExists(file)
      Files.delete(dir)
    }
  }

  @Test def showsNonRawAccess(): Unit = {
    val order = Some(MemoryOrder.Unordered)
    assertEquals(
      Op.Load(Type.Int, ptr, order).show + " arraylength",
      Op.Load(Type.Int, ptr, order, MemoryAccess.ArrayLength).show
    )
    assertEquals(
      Op.Store(Type.Long, ptr, Val.Long(42L)).show + " field",
      Op.Store(Type.Long, ptr, Val.Long(42L), None, MemoryAccess.Field).show
    )
  }
}
