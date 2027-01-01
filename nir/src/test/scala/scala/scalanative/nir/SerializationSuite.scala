package scala.scalanative
package nir

import java.nio.channels.FileChannel
import java.nio.file.{Files, Paths, StandardOpenOption}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.io.VirtualDirectory

class SerializationSuite {
  private implicit val pos: SourcePosition = SourcePosition.NoPosition
  private implicit val scopeId: ScopeId = ScopeId.TopLevel

  private val Int32x4 = Type.Vector(Type.Int, 4)
  private val Bool4 = Type.Vector(Type.Bool, 4)

  /** Writes a method to a file and reads it back. */
  private def roundTrip(defn: Defn.Define): Defn.Define = {
    val dir = Files.createTempDirectory("nir-serialization")
    val file = Paths.get("test.nir")
    try {
      val channel = FileChannel.open(
        dir.resolve(file),
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE
      )
      try serialization.serializeBinary(Seq(defn), channel)
      finally channel.close()
      serialization
        .deserializeBinary(VirtualDirectory.local(dir), file)
        .toList match {
        case (read: Defn.Define) :: Nil => read
        case defns => throw new AssertionError(s"unexpected definitions $defns")
      }
    } finally {
      Files.deleteIfExists(dir.resolve(file))
      Files.deleteIfExists(dir)
      ()
    }
  }

  private def method(
      attrs: Attrs,
      args: Seq[Type]
  )(body: (InstructionBuilder, Seq[Val]) => Unit): Defn.Define = {
    implicit val fresh: Fresh = Fresh()
    val buf = new InstructionBuilder()
    val params = args.map(Val.Local(fresh(), _))
    buf.label(fresh(), params)
    body(buf, params)
    buf.ret(Val.Unit)
    new Defn.Define(
      attrs,
      Global.Top("Test").member(Sig.Method("test", args :+ Type.Unit)),
      Type.Function(args, Type.Unit),
      buf.toSeq
    )
  }

  private def assertRoundTrip(defn: Defn.Define): Unit = {
    val read = roundTrip(defn)
    assertEquals(defn.name, read.name)
    assertEquals(defn.ty, read.ty)
    assertEquals(defn.attrs.toSeq, read.attrs.toSeq)
    assertEquals(defn.insts.toList, read.insts.toList)
  }

  @Test def vectorOperations(): Unit = assertRoundTrip {
    method(Attrs.None, Seq(Int32x4, Int32x4, Type.Int)) {
      case (buf, Seq(a, b, idx)) =>
        val unwind = Next.None
        val lane = buf.vectorExtract(a, idx, unwind)
        val changed = buf.vectorInsert(b, lane, Val.Int(3), unwind)
        val mixed =
          buf.vectorShuffle(a, changed, Seq(0, 4, 1, 5, 2, 6, 3, 7), unwind)
        assertEquals(Type.Vector(Type.Int, 8), mixed.ty)
        val less = buf.comp(Comp.Slt, Int32x4, a, changed, unwind)
        assertEquals(Bool4, less.ty)
        buf.conv(Conv.Sext, Int32x4, less, unwind)
        buf.bin(
          Bin.Iadd,
          Int32x4,
          a,
          Val.VectorValue(Type.Int, (1 to 4).map(Val.Int(_))),
          unwind
        )
        buf.bin(Bin.Isub, Int32x4, Val.Zero(Int32x4), b, unwind)
      case _ => fail()
    }
  }

  @Test def memoryAccesses(): Unit = assertRoundTrip {
    method(Attrs.None, Seq(Type.Ptr)) {
      case (buf, Seq(ptr)) =>
        for {
          alignment <- Seq(None, Some(1), Some(16))
          order <- Seq(None, Some(MemoryOrder.Unordered))
        } {
          val v =
            buf.load(Int32x4, ptr, Next.None, order, alignment = alignment)
          buf.store(Int32x4, ptr, v, Next.None, order, alignment = alignment)
        }
      case _ => fail()
    }
  }

  @Test def targetFeatures(): Unit = assertRoundTrip {
    val features = Seq("aarch64.sha2", "sse4.1")
    method(Attrs.None.withTargetFeatures(features), Nil)((_, _) => ())
  }
}
