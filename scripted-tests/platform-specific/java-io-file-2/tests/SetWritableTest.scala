object SetWritableTest {
  import Files._
  import Utils._
  def run(): Unit = {
    assert(willBeSetWritableFile.exists())
    assertOsSpecific(
      willBeSetWritableFile.canExecute(),
      "!willBeSetWritableFile.canExecute()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetWritableFile.canRead(),
      "!willBeSetWritableFile.canRead()"
    )(onUnix = false, onWindows = true)
    assert(!willBeSetWritableFile.canWrite())

    assert(willBeSetWritableFile.setWritable(true))
    assertOsSpecific(
      willBeSetWritableFile.canExecute(),
      "!willBeSetWritableFile.canExecute()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetWritableFile.canRead(),
      "!willBeSetWritableFile.canRead()"
    )(onUnix = false, onWindows = true)
    assert(willBeSetWritableFile.canWrite())

    assert(willBeSetWritableFile.setWritable(false))
    assertOsSpecific(
      willBeSetWritableFile.canExecute(),
      "!willBeSetWritableFile.canExecute()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetWritableFile.canRead(),
      "!willBeSetWritableFile.canRead()"
    )(onUnix = false, onWindows = true)
    assert(!willBeSetWritableFile.canWrite())

    assert(willBeSetWritableDirectory.exists())
    assertOsSpecific(
      willBeSetWritableDirectory.canExecute(),
      "!willBeSetWritableDirectory.canExecute()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetWritableDirectory.canRead(),
      "!willBeSetWritableDirectory.canRead()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetWritableDirectory.canWrite(),
      "!willBeSetWritableDirectory.canWrite()"
    )(onUnix = false, onWindows = true)

    assertOsSpecific(
      willBeSetWritableDirectory.setWritable(true),
      "willBeSetWritableDirectory.setWritable(true)"
    )(onUnix = true, onWindows = false)
    assertOsSpecific(
      willBeSetWritableDirectory.canExecute(),
      "!willBeSetWritableDirectory.canExecute()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetWritableDirectory.canRead(),
      "!willBeSetWritableDirectory.canRead()"
    )(onUnix = false, onWindows = true)
    assert(willBeSetWritableDirectory.canWrite())

    assertOsSpecific(
      willBeSetWritableDirectory.setWritable(false),
      "willBeSetWritableDirectory.setWritable(false)"
    )(onUnix = true, onWindows = false)
    assertOsSpecific(
      willBeSetWritableDirectory.canExecute(),
      "!willBeSetWritableDirectory.canExecute()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetWritableDirectory.canRead(),
      "!willBeSetWritableDirectory.canRead()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetWritableDirectory.canWrite(),
      "!willBeSetWritableDirectory.canWrite()"
    )(onUnix = false, onWindows = true)

    assert(!nonexistentFile.exists)
    assert(!nonexistentFile.setWritable(true))

  }
}
