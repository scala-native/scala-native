package org.scalanative.testsuite.javalib.lang

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform._

class EnvironmentTest {
  import ProcessUtils._

  private final val MixedName = "Scala_Native_Env_Mixed_Case"

  private def namesLike(env: java.util.Map[String, String], name: String) = {
    val names = List.newBuilder[String]
    env.forEach((k, _) => if (k.equalsIgnoreCase(name)) names += k)
    names.result()
  }

  @Test def getenvMapKeepsOriginalNames(): Unit = {
    val env = System.getenv()
    assertTrue(env.containsKey(MixedName))
    assertEquals("mixed", env.get(MixedName))
    assertEquals(
      List(MixedName),
      namesLike(env, MixedName)
    )
  }

  @Test def getenvMapLookupIsCaseSensitive(): Unit = {
    val env = System.getenv()
    assertFalse(env.containsKey(MixedName.toUpperCase()))
    assertNull(env.get(MixedName.toLowerCase()))
  }

  // As on the JDK, getenv(name) reads the values of the getenv() map, so
  // libraries swapping its entries (system-stubs) affect both overloads
  @Test def getenvNameReadsTheGetenvMap(): Unit = {
    val env = System.getenv()
    assertFalse(env.isEmpty())
    env.forEach((name, value) => assertSame(name, value, System.getenv(name)))
  }

  @Test def getenvNameIgnoresCaseOnWindows(): Unit = {
    assumeTrue("Windows only", isWindows)
    assertEquals("mixed", System.getenv("sCALA_nATIVE_eNV_mIXED_cASE"))
    assertEquals("mixed", System.getenv(MixedName.toLowerCase()))
    assertNull(System.getenv(MixedName + "_"))
  }

  @Test def getenvNameFoldingIgnoresDefaultLocale(): Unit = {
    assumeTrue("Windows only", isWindows)
    withDefaultLocale("tr-TR") {
      assertEquals("mixed", System.getenv("scala_native_env_mixed_case"))
      assertEquals("mixed", System.getenv("SCALA_NATIVE_ENV_MIXED_CASE"))
      // Each UTF-16 unit is upper-cased on its own: dotless i folds to I,
      // dotted capital I does not.
      assertEquals("mixed", System.getenv("SCALA_NATIVE_ENV_MıXED_CASE"))
      assertNull(System.getenv("SCALA_NATIVE_ENV_MİXED_CASE"))
    }
  }

  @Test def processBuilderEnvironmentKeepsOriginalNames(): Unit = {
    val env = new ProcessBuilder("unused").environment()
    assertEquals("mixed", env.get(MixedName))
    assertFalse(env.containsKey(MixedName.toUpperCase()))
  }

  private def childEnvironment(pb: ProcessBuilder): List[(String, String)] = {
    val proc = pb.redirectErrorStream(true).start()
    val bytes = new ByteArrayOutputStream()
    val in = proc.getInputStream()
    val buf = new Array[Byte](4096)
    var n = in.read(buf)
    while (n != -1) {
      bytes.write(buf, 0, n)
      n = in.read(buf)
    }
    // cmd /u writes UTF-16LE, so non-ASCII values survive the pipe.
    val out = new String(bytes.toByteArray(), StandardCharsets.UTF_16LE)
    assertProcessExitOrTimeout(proc)
    out.split("\r?\n").toList.filter(_.nonEmpty).map { line =>
      val idx = line.indexOf('=', 1)
      (line.substring(0, idx), line.substring(idx + 1))
    }
  }

  private def windowsSet(): ProcessBuilder =
    new ProcessBuilder("cmd.exe", "/d", "/u", "/c", "set")

  @Test def childSeesSinglePathAfterReplacingIt(): Unit = {
    assumeTrue("Windows only", isWindows)
    val pb = windowsSet()
    val env = pb.environment()
    val pathNames = namesLike(env, "path")
    assertEquals(1, pathNames.size)
    val original = env.remove(pathNames.head)
    env.put("PATH", original)

    val paths = childEnvironment(pb).filter(_._1.equalsIgnoreCase("path"))
    assertEquals(List("PATH" -> original), paths)
  }

  @Test def childSeesNamesWithOriginalCase(): Unit = {
    assumeTrue("Windows only", isWindows)
    val pb = windowsSet()
    val value = "vąl→日"
    pb.environment().put("Sn_Env_Child_Var", value)

    val vars = childEnvironment(pb).filter(
      _._1.equalsIgnoreCase("sn_env_child_var")
    )
    assertEquals(List("Sn_Env_Child_Var" -> value), vars)
    val mixed = childEnvironment(windowsSet()).filter(_._1 == MixedName)
    assertEquals(List(MixedName -> "mixed"), mixed)
  }

  @Test def childEnvironmentBlockIsSortedIgnoringCase(): Unit = {
    assumeTrue("Windows only", isWindows)
    val pb = windowsSet()
    val env = pb.environment()
    env.clear()
    env.put("SystemRoot", System.getenv("SystemRoot"))
    List("zz_sn", "Mm_SN", "AA_SN", "a_sn_", "[_sn", "_sn")
      .foreach(env.put(_, "1"))

    val names = childEnvironment(pb)
      .map(_._1)
      .filter(_.toLowerCase().contains("_sn"))
    assertEquals(List("AA_SN", "a_sn_", "Mm_SN", "zz_sn", "[_sn", "_sn"), names)
  }

  @Test def processBuilderEnvironmentIsCaseSensitive(): Unit = {
    val pb = new ProcessBuilder("unused")
    val env = pb.environment()
    env.put("Sn_Env_Dup", "a")
    env.put("SN_ENV_DUP", "b")
    assertEquals(
      List("SN_ENV_DUP", "Sn_Env_Dup"),
      namesLike(env, "sn_env_dup").sorted
    )
    assertNull(env.remove("sn_env_dup"))
    assertEquals("a", env.get("Sn_Env_Dup"))
    assertEquals("b", env.remove("SN_ENV_DUP"))
    assertEquals(List("Sn_Env_Dup"), namesLike(env, "sn_env_dup"))
  }

  @Test def childReceivesNamesDifferingOnlyInCase(): Unit = {
    assumeTrue("Windows only", isWindows)
    val pb = windowsSet()
    pb.environment().put("Sn_Env_Dup", "a")
    pb.environment().put("SN_ENV_DUP", "b")
    val vars = childEnvironment(pb).filter(_._1.equalsIgnoreCase("sn_env_dup"))
    assertEquals(
      List("SN_ENV_DUP" -> "b", "Sn_Env_Dup" -> "a"),
      vars.sortBy(_._1)
    )
  }

  @Test def processBuilderEnvironmentRejectsInvalidEntriesOnWindows(): Unit = {
    assumeTrue("Windows only", isWindows)
    val env = new ProcessBuilder("unused").environment()
    assertThrows(
      classOf[IllegalArgumentException],
      env.put("SN_A=B", "1")
    )
    assertThrows(
      classOf[IllegalArgumentException],
      env.put("SN_A\u0000", "1")
    )
    assertThrows(
      classOf[IllegalArgumentException],
      env.put("SN_A", "x\u0000")
    )
    assertThrows(classOf[NullPointerException], env.put(null, "1"))
    assertFalse(env.containsKey("SN_A=B"))
    env.put("=SN:", "leading equals is allowed")
    assertEquals("leading equals is allowed", env.get("=SN:"))
  }
}
