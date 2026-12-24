object SetReadableTest {
  import Files._
  import Utils._

  def run(): Unit = {
    assert(willBeSetReadableFile.exists())
    // Winodws (JVM) complience
    assertOsSpecific(
      willBeSetReadableFile.canExecute(),
      "!willBeSetReadableFile.canExecute()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetReadableFile.canRead(),
      "!willBeSetReadableFile.canRead()"
    )(onUnix = false, onWindows = true)
    assert(!willBeSetReadableFile.canWrite())

    assert(willBeSetReadableFile.setReadable(true))
    // Winodws (JVM) complience
    assertOsSpecific(
      willBeSetReadableFile.canExecute(),
      "!willBeSetReadableFile.canExecute()"
    )(onUnix = false, onWindows = true)
    assert(willBeSetReadableFile.canRead())
    assert(!willBeSetReadableFile.canWrite())

    assertOsSpecific(
      willBeSetReadableFile.setReadable(false),
      "willBeSetReadableFile.setReadable(false)"
    )(onUnix = true, onWindows = false)
    assertOsSpecific(
      willBeSetReadableFile.canExecute(),
      "!willBeSetReadableFile.canExecute()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetReadableFile.canRead(),
      "!willBeSetReadableFile.canRead()"
    )(onUnix = false, onWindows = true)
    assert(!willBeSetReadableFile.canWrite())

    assert(willBeSetReadableDirectory.exists())
    // Winodws (JVM) complience
    assertOsSpecific(
      willBeSetReadableDirectory.canExecute(),
      "!willBeSetReadableDirectory.canExecute()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetReadableDirectory.canRead(),
      "!willBeSetReadableDirectory.canRead()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetReadableDirectory.canWrite(),
      "!willBeSetReadableDirectory.canWrite()"
    )(onUnix = false, onWindows = true)

    assert(willBeSetReadableDirectory.setReadable(true))
    assertOsSpecific(
      willBeSetReadableDirectory.canExecute(),
      "!willBeSetReadableDirectory.canExecute()"
    )(onUnix = false, onWindows = true)
    assert(willBeSetReadableDirectory.canRead())
    assertOsSpecific(
      willBeSetReadableDirectory.canWrite(),
      "!willBeSetReadableDirectory.canWrite()"
    )(onUnix = false, onWindows = true)

    assertOsSpecific(
      willBeSetReadableDirectory.setReadable(false),
      "willBeSetReadableDirectory.setReadable(false)"
    )(onUnix = true, onWindows = false)
    assertOsSpecific(
      willBeSetReadableDirectory.canExecute(),
      "!willBeSetReadableDirectory.canExecute()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetReadableDirectory.canRead(),
      "!willBeSetReadableDirectory.canRead()"
    )(onUnix = false, onWindows = true)
    assertOsSpecific(
      willBeSetReadableDirectory.canWrite(),
      "!willBeSetReadableDirectory.canWrite()"
    )(onUnix = false, onWindows = true)

    assert(!nonexistentFile.exists)
    assertOsSpecific(
      nonexistentFile.setReadable(true),
      "!nonexistentFile.setReadable(true)"
    )(onUnix = false, onWindows = true)

  }
}
