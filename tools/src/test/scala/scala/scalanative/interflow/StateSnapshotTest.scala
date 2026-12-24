package scala.scalanative
package interflow

import org.junit.Assert._
import org.junit.Test

class StateSnapshotTest {
  private implicit val pos: nir.SourcePosition = nir.SourcePosition.NoPosition
  private implicit val scopeId: nir.ScopeId = nir.ScopeId.TopLevel

  private def value(id: Long): nir.Val = nir.Val.Long(id)

  // The class is only compared, by `VirtualInstance.equals`
  private def instance(values: nir.Val*): VirtualInstance =
    VirtualInstance(ClassKind, cls = null, values.toArray, zone = None)

  private def newState(): State = {
    val state = new State(nir.Local(0), inOuterRegion = false, nir.Fresh())(
      preserveDebugInfo = false
    )
    (1L to 20L).foreach(id => state.storeLocal(nir.Local(id), value(id)))
    state.heap(1L) = instance(value(1), value(2))
    state.heap(2L) = EscapedInstance(value(3))
    state
  }

  @Test def matchesTheUnchangedState(): Unit = {
    val state = newState()
    val snapshot = state.snapshot()
    assertTrue(snapshot.matches(state))
    assertTrue(snapshot.matches(newState()))
    state.storeLocal(nir.Local(5), value(5))
    assertTrue(snapshot.matches(state))
  }

  @Test def seesChangedLocals(): Unit = {
    val changed = newState()
    val snapshot = changed.snapshot()
    changed.storeLocal(nir.Local(5), value(-5))
    assertFalse(snapshot.matches(changed))

    val added = newState()
    added.storeLocal(nir.Local(21), value(21))
    assertFalse(snapshot.matches(added))
    assertFalse(added.snapshot().matches(newState()))
  }

  @Test def seesChangedHeap(): Unit = {
    val updated = newState()
    val snapshot = updated.snapshot()
    // Virtual instances are updated in place
    updated.heap(1L).asInstanceOf[VirtualInstance].values(0) = value(-1)
    assertFalse(snapshot.matches(updated))

    val replaced = newState()
    replaced.heap(2L) = EscapedInstance(value(-3))
    assertFalse(snapshot.matches(replaced))

    val added = newState()
    added.heap(3L) = instance()
    assertFalse(snapshot.matches(added))
    assertFalse(added.snapshot().matches(newState()))
  }
}
