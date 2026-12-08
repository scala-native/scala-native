package scala.scalanative.runtime

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.stdlib.{getenv, setenv, unsetenv}
import scala.scalanative.posix.sys.resource._
import scala.scalanative.posix.sys.resourceOps._
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

@extern private object OpenFilesLimitExterns {
  @name("scalanative_raiseOpenFilesLimit")
  def raise(): Unit = extern

  @name("scalanative_raiseOpenFilesLimitOnStartup")
  def raiseOnStartup(): Unit = extern
}

class OpenFilesLimitTest {
  private val lowered = 512.toUSize

  /** Runs `body` with the soft limit lowered, returns the soft and hard limits
   *  seen afterwards. Restores the original limit.
   */
  private def withLoweredLimit(body: => Unit): (rlim_t, rlim_t) =
    Zone.acquire { implicit z =>
      val rl = alloc[rlimit]()
      assertEquals(0, getrlimit(RLIMIT_NOFILE, rl))
      val original = rl.rlim_cur
      val hard = rl.rlim_max
      assumeTrue(s"hard limit $hard too low", hard > lowered)
      rl.rlim_cur = lowered
      assertEquals(0, setrlimit(RLIMIT_NOFILE, rl))
      try {
        body
        assertEquals(0, getrlimit(RLIMIT_NOFILE, rl))
        (rl.rlim_cur, hard)
      } finally {
        rl.rlim_cur = original
        setrlimit(RLIMIT_NOFILE, rl)
      }
    }

  @Test def raisesSoftLimitTowardsHardLimit(): Unit =
    if (!LinktimeInfo.isWindows) {
      val (soft, hard) = withLoweredLimit(OpenFilesLimitExterns.raise())
      val cap = (1 << 20).toUSize
      val macOpenMax = 10240.toUSize
      val unlimitedHard = hard == RLIM_INFINITY
      val expected =
        if (unlimitedHard) cap
        else if (LinktimeInfo.isMac) hard.min(cap)
        else hard
      if (LinktimeInfo.isLinux) assertEquals(expected, soft)
      else if (LinktimeInfo.isMac) {
        // Older macOS versions accept at most OPEN_MAX
        if (soft != macOpenMax) assertEquals(expected, soft)
      } else {
        assertTrue(s"soft $soft not raised", soft > lowered)
        assertTrue(
          s"soft $soft above hard $hard",
          unlimitedHard || soft <= hard
        )
      }
    }

  @Test def optOutKeepsSoftLimit(): Unit =
    if (!LinktimeInfo.isWindows) {
      val name = c"SCALANATIVE_NO_MAX_FD_LIMIT"
      val inherited = getenv(name) != null
      if (!inherited) assertEquals(0, setenv(name, c"1", 0))
      try {
        val (soft, _) = withLoweredLimit(OpenFilesLimitExterns.raiseOnStartup())
        assertEquals(lowered, soft)
      } finally if (!inherited) unsetenv(name)
    }
}
