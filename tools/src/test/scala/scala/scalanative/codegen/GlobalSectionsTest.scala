package scala.scalanative.codegen

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.ConfigTest.withClangTargeting

class GlobalSectionsTest {
  import GlobalSections._

  /* Issue #5597: the runtime, compiled by clang for its own target, finds the
   * sections by the names of that target's object format.
   */
  @Test def sectionsAreNamedForTheTargetOfClang(): Unit = {
    withClangTargeting("aarch64-unknown-linux-gnu") { config =>
      assertEquals("sn_global_objects", GlobalObjects.llvmName(config))
      assertEquals("sn_strings", Strings.llvmName(config))
    }
    withClangTargeting("arm64-apple-darwin25.6.0") { config =>
      assertEquals("__DATA,__sn_globals", GlobalObjects.llvmName(config))
    }
    withClangTargeting("x86_64-pc-windows-msvc") { config =>
      assertEquals(".snglob$M", GlobalObjects.llvmName(config))
    }
  }
}
