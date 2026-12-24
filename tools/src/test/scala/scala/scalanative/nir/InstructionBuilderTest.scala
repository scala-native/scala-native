package scala.scalanative
package nir

import org.junit.Assert._
import org.junit.Test

class InstructionBuilderTest {
  private implicit val pos: SourcePosition = SourcePosition.NoPosition
  private implicit val scope: ScopeId = ScopeId.TopLevel

  private def lets(builder: InstructionBuilder, count: Int): Seq[Val.Local] =
    Seq.fill(count)(builder.let(Op.Copy(Val.Int(count)), Next.None))

  @Test def emptyBuilder(): Unit = {
    val builder = new InstructionBuilder()(Fresh())
    assertEquals(0, builder.size)
    assertEquals(Seq.empty, builder.toSeq)
    assertFalse(builder.exists(_ => true))
    builder.foreach(_ => fail("no instructions"))
    assertEquals(None, builder.updateLetInst(Local(1))(identity))
  }

  @Test def keepsInstructionsInOrder(): Unit = {
    implicit val fresh: Fresh = Fresh()
    val builder = new InstructionBuilder()
    val first = lets(builder, 100)
    val other = new InstructionBuilder()
    val second = lets(other, 50)
    builder ++= other
    builder ++= new InstructionBuilder()
    val third = new InstructionBuilder()
    lets(third, 7)
    builder ++= third.toSeq
    builder ++= third.toSeq.toList
    builder.ret(Val.Unit)

    val insts = builder.toSeq
    assertEquals(100 + 50 + 7 + 7 + 1, builder.size)
    assertEquals(builder.size, insts.size)
    assertEquals(
      (first ++ second).map(_.id),
      insts.take(150).collect { case Inst.Let(id, _, _) => id }
    )
    assertEquals(third.toSeq ++ third.toSeq, insts.slice(150, 164))
    assertEquals(Inst.Ret(Val.Unit), insts.last)

    var visited = Vector.empty[Inst]
    builder.foreach(visited :+= _)
    assertEquals(insts, visited)
    assertTrue(builder.exists(_.isInstanceOf[Inst.Ret]))
    assertFalse(builder.exists(_.isInstanceOf[Inst.Jump]))
    // The other builders are not changed
    assertEquals(50, other.size)
    assertEquals(7, third.size)
  }

  @Test def updatesALet(): Unit = {
    implicit val fresh: Fresh = Fresh()
    val builder = new InstructionBuilder()
    val locals = lets(builder, 10)
    val target = locals(6).id
    val patched = builder.updateLetInst(target) { let =>
      let.copy(op = Op.Copy(Val.True))(let.pos, let.scopeId)
    }
    assertEquals(Some(Op.Copy(Val.True)), patched.map(_.op))
    assertEquals(patched.get, builder.toSeq(6))
    assertEquals(10, builder.size)
    assertEquals(None, builder.updateLetInst(Local(-1))(identity))
  }
}
