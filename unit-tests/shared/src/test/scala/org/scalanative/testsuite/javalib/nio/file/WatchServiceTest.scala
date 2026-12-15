package org.scalanative.testsuite.javalib.nio.file

import java.nio.file.StandardWatchEventKinds._
import java.nio.file._
import java.util.concurrent.TimeUnit

import scala.collection.mutable

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

/* Native WatchService exists only on Windows. On the JVM restrict to the
 * platforms whose watcher is notification based, not polling.
 */
class WatchServiceTest {
  private val Timeout = TimeUnit.SECONDS.toNanos(20)

  @Before def onlyOnSupportedPlatforms(): Unit =
    assumeTrue(
      "WatchService is implemented only on Windows",
      Platform.isWindows || (Platform.executingInJVM && Platform.isLinux)
    )

  private def withWatcher(body: (Path, WatchService) => Unit): Unit = {
    val dir = Files.createTempDirectory("watch")
    val ws = dir.getFileSystem().newWatchService()
    try body(dir, ws)
    finally {
      ws.close()
      deleteRecursively(dir)
    }
  }

  private def deleteRecursively(path: Path): Unit = {
    if (Files.isDirectory(path)) {
      val stream = Files.newDirectoryStream(path)
      try stream.forEach(p => deleteRecursively(p))
      finally stream.close()
    }
    Files.deleteIfExists(path)
  }

  private case class Event(kind: String, name: String, count: Int)

  /* Collects events of `key` until `done` holds for everything seen so far,
   * tolerating any interleaving with duplicated or overflowed notifications.
   */
  private def collectUntil(ws: WatchService, key: WatchKey)(
      done: Seq[Event] => Boolean
  ): Seq[Event] = {
    val seen = mutable.ArrayBuffer.empty[Event]
    val deadline = System.nanoTime() + Timeout
    while (!done(seen.toSeq) && System.nanoTime() < deadline) {
      val signalled = ws.poll(100, TimeUnit.MILLISECONDS)
      if (signalled != null) {
        assertSame(key, signalled)
        signalled.pollEvents().forEach { e =>
          val name = if (e.context() == null) null else e.context().toString
          seen += Event(e.kind().name(), name, e.count())
        }
        signalled.reset()
      }
    }
    seen.toSeq
  }

  private def overflowed(events: Seq[Event]) =
    events.exists(_.kind == "OVERFLOW")

  private def has(kind: String, name: String)(events: Seq[Event]) =
    overflowed(events) || events.exists(e => e.kind == kind && e.name == name)

  @Test def createModifyDelete(): Unit = withWatcher { (dir, ws) =>
    val key = dir.register(ws, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE)
    val file = dir.resolve("a.txt")

    Files.write(file, "hello".getBytes())
    val created = collectUntil(ws, key)(has("ENTRY_CREATE", "a.txt"))
    assertTrue(s"create: $created", has("ENTRY_CREATE", "a.txt")(created))

    Files.write(file, "changed".getBytes())
    val modified = collectUntil(ws, key)(has("ENTRY_MODIFY", "a.txt"))
    assertTrue(s"modify: $modified", has("ENTRY_MODIFY", "a.txt")(modified))

    Files.delete(file)
    val deleted = collectUntil(ws, key)(has("ENTRY_DELETE", "a.txt"))
    assertTrue(s"delete: $deleted", has("ENTRY_DELETE", "a.txt")(deleted))
    assertTrue(key.isValid())
  }

  @Test def renameIsDeleteAndCreate(): Unit = withWatcher { (dir, ws) =>
    val from = Files.createFile(dir.resolve("from"))
    val key = dir.register(ws, ENTRY_CREATE, ENTRY_DELETE)
    Files.move(from, dir.resolve("to"))
    def done(events: Seq[Event]) =
      has("ENTRY_DELETE", "from")(events) && has("ENTRY_CREATE", "to")(events)
    val events = collectUntil(ws, key)(done)
    assertTrue(s"rename: $events", done(events))
  }

  @Test def onlyRegisteredKindsAreReported(): Unit = withWatcher { (dir, ws) =>
    val key = dir.register(ws, ENTRY_DELETE)
    val file = Files.createFile(dir.resolve("f"))
    Files.write(file, "x".getBytes())
    Files.delete(file)
    val events = collectUntil(ws, key)(has("ENTRY_DELETE", "f"))
    assertTrue(s"delete: $events", has("ENTRY_DELETE", "f")(events))
    val unexpected = events.filter(e => e.kind != "ENTRY_DELETE")
    assertTrue(
      s"unexpected: $events",
      unexpected.forall(_.kind == "OVERFLOW")
    )
  }

  @Test def subdirectoriesAreEntries(): Unit = withWatcher { (dir, ws) =>
    val key = dir.register(ws, ENTRY_CREATE, ENTRY_DELETE)
    val sub = Files.createDirectory(dir.resolve("sub"))
    Files.createFile(sub.resolve("nested"))
    val events = collectUntil(ws, key)(has("ENTRY_CREATE", "sub"))
    assertTrue(s"create: $events", has("ENTRY_CREATE", "sub")(events))
    assertFalse(s"nested: $events", events.exists(_.name == "nested"))
  }

  @Test def manyEventsAreCountedOrOverflow(): Unit = withWatcher { (dir, ws) =>
    val key = dir.register(ws, ENTRY_CREATE)
    val n = 1000
    for (i <- 0 until n) Files.createFile(dir.resolve(s"m$i"))
    def total(events: Seq[Event]) =
      events.filter(_.kind == "ENTRY_CREATE").map(_.count).sum
    val events =
      collectUntil(ws, key)(es => overflowed(es) || total(es) >= n)
    assertTrue(
      s"got ${total(events)} creates",
      overflowed(events) || total(events) == n
    )
  }

  @Test def keyLifecycle(): Unit = withWatcher { (dir, ws) =>
    val key = dir.register(ws, ENTRY_CREATE)
    assertSame(key, dir.register(ws, ENTRY_CREATE, ENTRY_DELETE))
    assertSame(dir, key.watchable())
    assertTrue(key.isValid())
    assertNull(ws.poll())
    assertNull(ws.poll(50, TimeUnit.MILLISECONDS))

    Files.createFile(dir.resolve("x"))
    val signalled = ws.poll(20, TimeUnit.SECONDS)
    assertSame(key, signalled)
    // Not requeued until reset.
    assertNull(ws.poll(50, TimeUnit.MILLISECONDS))
    signalled.pollEvents()
    assertTrue(signalled.reset())

    key.cancel()
    assertFalse(key.isValid())
    assertFalse(key.reset())
    key.cancel()
  }

  @Test def pollEventsWithoutPollingService(): Unit = withWatcher { (dir, ws) =>
    val key = dir.register(ws, ENTRY_CREATE)
    Files.createFile(dir.resolve("y"))
    val deadline = System.nanoTime() + Timeout
    var events = key.pollEvents()
    while (events.isEmpty() && System.nanoTime() < deadline) {
      Thread.sleep(20)
      events = key.pollEvents()
    }
    assertFalse(events.isEmpty())
  }

  @Test def deletingWatchedDirectoryInvalidatesKey(): Unit = withWatcher {
    (dir, ws) =>
      val sub = Files.createDirectory(dir.resolve("gone"))
      val key = sub.register(ws, ENTRY_CREATE, ENTRY_DELETE)
      Files.createFile(sub.resolve("q"))
      Files.delete(sub.resolve("q"))
      Files.delete(sub)
      val deadline = System.nanoTime() + Timeout
      while (key.isValid() && System.nanoTime() < deadline) {
        val k = ws.poll(100, TimeUnit.MILLISECONDS)
        if (k != null) {
          k.pollEvents()
          k.reset()
        }
      }
      assertFalse(key.isValid())
      assertFalse(key.reset())
  }

  @Test def registerRejectsInvalidArguments(): Unit = withWatcher { (dir, ws) =>
    assertThrows(classOf[IllegalArgumentException], dir.register(ws))
    assertThrows(
      classOf[IllegalArgumentException],
      dir.register(ws, OVERFLOW)
    )
    assertThrows(
      classOf[NoSuchFileException],
      dir.resolve("missing").register(ws, ENTRY_CREATE)
    )
    val file = Files.createFile(dir.resolve("plain"))
    assertThrows(
      classOf[NotDirectoryException],
      file.register(ws, ENTRY_CREATE)
    )
  }

  @Test def closedServiceThrows(): Unit = withWatcher { (dir, ws) =>
    val key = dir.register(ws, ENTRY_CREATE)
    ws.close()
    ws.close()
    assertFalse(key.isValid())
    assertThrows(classOf[ClosedWatchServiceException], ws.poll())
    assertThrows(
      classOf[ClosedWatchServiceException],
      ws.poll(10, TimeUnit.MILLISECONDS)
    )
    assertThrows(classOf[ClosedWatchServiceException], ws.take())
    assertThrows(
      classOf[ClosedWatchServiceException],
      dir.register(ws, ENTRY_CREATE)
    )
  }

  @Test def closeWakesBlockedTake(): Unit = {
    assumeTrue(Platform.isMultithreadingEnabled)
    withWatcher { (dir, ws) =>
      dir.register(ws, ENTRY_CREATE)
      @volatile var thrown: Throwable = null
      val taker = new Thread(() => {
        try ws.take()
        catch { case t: Throwable => thrown = t }
        ()
      })
      taker.setDaemon(true)
      taker.start()
      Thread.sleep(200)
      ws.close()
      taker.join(TimeUnit.SECONDS.toMillis(20))
      assertFalse(taker.isAlive())
      assertTrue(
        s"got $thrown",
        thrown.isInstanceOf[ClosedWatchServiceException]
      )
    }
  }

  @Test def pollReturnsKeySignalledFromAnotherThread(): Unit = {
    assumeTrue(Platform.isMultithreadingEnabled)
    withWatcher { (dir, ws) =>
      val key = dir.register(ws, ENTRY_CREATE)
      val writer = new Thread(() => {
        Thread.sleep(200)
        Files.createFile(dir.resolve("late"))
        ()
      })
      writer.start()
      assertSame(key, ws.poll(20, TimeUnit.SECONDS))
      writer.join()
    }
  }
}
