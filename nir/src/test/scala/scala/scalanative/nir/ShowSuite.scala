package scala.scalanative.nir

import org.junit.Assert._
import org.junit.Test

class ShowSuite {
  @Test def escapesNewLinesInStrings(): Unit = {
    def show(s: String) = Show(Val.String(s))
    assertEquals("\"\\nb\"", show("\nb"))
    assertEquals("\"a\\nb\"", show("a\nb"))
    assertEquals("\"$\\n\"", show("$\n"))
    assertEquals("\"\uD83D\uDE00\\n\"", show("\uD83D\uDE00\n"))
  }

  @Test def vectors(): Unit = {
    val ty = Type.Vector(Type.Int, 2)
    val value = Val.VectorValue(Type.Int, Seq(Val.Int(1), Val.Int(2)))
    val a = Val.Local(Local(1), ty)
    assertEquals("<2 x int>", ty.show)
    assertEquals("vectorvalue int <int 1, int 2>", value.show)
    assertEquals(
      "vectorextract %1 : <2 x int>, int 0",
      Op.VectorExtract(a, Val.Int(0)).show
    )
    assertEquals(
      "vectorinsert %1 : <2 x int>, int 7, int 1",
      Op.VectorInsert(a, Val.Int(7), Val.Int(1)).show
    )
    assertEquals(
      "vectorshuffle %1 : <2 x int>, %1 : <2 x int>, <0, 3>",
      Op.VectorShuffle(a, a, Seq(0, 3)).show
    )
    assertEquals(
      "load[<2 x int>] %2 : ptr align 16",
      Op.Load(ty, Val.Local(Local(2), Type.Ptr), alignment = Some(16)).show
    )
  }

  @Test def targetFeatures(): Unit =
    assertEquals(
      "target-features(\"aarch64.sha2\", \"x86.sse4.1\")",
      Attrs.None
        .withTargetFeatures(Seq("aarch64.sha2", "x86.sse4.1"))
        .toSeq
        .head
        .show
    )
}
