object SetReadOnlyTest {
  import Files._
  import Utils._

  def run(): Unit = {
    assert(willBeSetReadOnlyFile.exists())
    assert(willBeSetReadOnlyFile.canRead())
    assert(willBeSetReadOnlyFile.canWrite())
    assert(willBeSetReadOnlyFile.canExecute())

    assert(willBeSetReadOnlyFile.setReadOnly())
    assert(willBeSetReadOnlyFile.canRead())
    assert(!willBeSetReadOnlyFile.canWrite())
    assert(willBeSetReadOnlyFile.canExecute())

    assert(willBeSetReadOnlyDirectory.exists())
    assert(willBeSetReadOnlyDirectory.canRead())
    assert(willBeSetReadOnlyDirectory.canWrite())
    assert(willBeSetReadOnlyDirectory.canExecute())

    assertOsSpecific(
      willBeSetReadOnlyDirectory.setReadOnly(),
      "willBeSetReadOnlyDirectory.setReadOnly()"
    )(onUnix = true, onWindows = false)
    assert(willBeSetReadOnlyDirectory.canRead())
    assertOsSpecific(
      willBeSetReadOnlyDirectory.canWrite(),
      "!willBeSetReadOnlyDirectory.canWrite()"
    )(onUnix = false, onWindows = true)
    assert(willBeSetReadOnlyDirectory.canExecute())

    assert(!nonexistentFile.exists)
    assert(!nonexistentFile.setReadOnly())
  }
}
