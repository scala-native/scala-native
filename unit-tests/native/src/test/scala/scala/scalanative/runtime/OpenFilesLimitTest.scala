package scala.scalanative.runtime

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.sys.resource._
import scala.scalanative.posix.sys.resourceOps._
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

@extern private object OpenFilesLimitExterns {
  @name("scalanative_raiseOpenFilesLimit")
  def raise(): Unit = extern
}

class OpenFilesLimitTest {
  @Test def raisesSoftLimitTowardsHardLimit(): Unit =
    if (!LinktimeInfo.isWindows) Zone.acquire { implicit z =>
      val rl = alloc[rlimit]()
      assertEquals(0, getrlimit(RLIMIT_NOFILE, rl))
      val original = rl.rlim_cur
      val hard = rl.rlim_max
      val lowered = 512.toUSize
      assumeTrue(s"hard limit $hard too low", hard > lowered)

      rl.rlim_cur = lowered
      assertEquals(0, setrlimit(RLIMIT_NOFILE, rl))
      try {
        OpenFilesLimitExterns.raise()
        assertEquals(0, getrlimit(RLIMIT_NOFILE, rl))
        val soft = rl.rlim_cur
        val cap = (1 << 20).toUSize
        val unlimitedHard = hard == RLIM_INFINITY
        if (LinktimeInfo.isLinux)
          assertEquals(if (unlimitedHard) cap else hard, soft)
        else if (LinktimeInfo.isMac) {
          val expected = if (unlimitedHard || hard > cap) cap else hard
          // Older macOS versions accept at most OPEN_MAX
          if (soft != 10240.toUSize) assertEquals(expected, soft)
        } else {
          assertTrue(s"soft $soft not raised", soft > lowered)
          assertTrue(
            s"soft $soft above hard $hard",
            unlimitedHard || soft <= hard
          )
        }
      } finally {
        rl.rlim_cur = original
        setrlimit(RLIMIT_NOFILE, rl)
      }
    }
}
