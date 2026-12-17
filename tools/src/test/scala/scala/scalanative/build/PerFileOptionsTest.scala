package scala.scalanative.build

import java.nio.file.{Files, Paths}

import org.junit.Assert._
import org.junit.Test

class PerFileOptionsTest {

  private val rules = PerFileOptions.parseAll(
    """eh.c,platform/posix/libunwind/.*@-fno-omit-frame-pointer ;
      |  platform/posix/libunwind/.*,-.*\.S@-fno-lto, -O1 ;
      |""".stripMargin
  )

  @Test def parsesRules(): Unit = {
    assertEquals(2, rules.size)
    assertEquals(
      "eh.c,platform/posix/libunwind/.*@-fno-omit-frame-pointer",
      rules(0).rule
    )
    assertEquals(
      "platform/posix/libunwind/.*,-.*\\.S@-fno-lto, -O1",
      rules(1).rule
    )
  }

  @Test def matchesWholeRelativePath(): Unit = {
    val root = Paths.get("lib", "scala-native")
    def optionsFor(path: String) =
      PerFileOptions.optionsFor(rules, root, root.resolve(path))
    assertEquals(Seq("-fno-omit-frame-pointer"), optionsFor("eh.c"))
    assertEquals(Nil, optionsFor("gc/eh.c"))
    assertEquals(Nil, optionsFor("eh.cpp"))
    assertEquals(
      Seq("-fno-omit-frame-pointer", "-fno-lto", "-O1"),
      optionsFor("platform/posix/libunwind/libunwind.cpp")
    )
    assertEquals(
      Seq("-fno-omit-frame-pointer"),
      optionsFor("platform/posix/libunwind/UnwindRegistersSave.S")
    )
  }

  @Test def keepsEscapedCommas(): Unit = {
    assertEquals(
      Seq("-Wa,--noexecstack", "-O1"),
      PerFileOptions.parse(".*[.]S@-Wa\\,--noexecstack,-O1").options
    )
    assertEquals(
      Seq("-DSEP=,"),
      PerFileOptions.parse(".*[.]c@-DSEP=\\,").options
    )
  }

  @Test def rejectsInvalidRules(): Unit = {
    for (rule <- Seq("eh.c", "@-O1", "eh.c@", "-eh.c@-O1"))
      assertThrows(
        classOf[BuildException],
        () => PerFileOptions.parse(rule)
      )
  }

  @Test def loadsFromDescriptor(): Unit = {
    val dir = Files.createTempDirectory("scala-native-descriptor-test")
    val file = dir.resolve("scala-native.properties")
    try {
      IO.write(
        file,
        """compile.per_file_options = \
          |  a/.*[.]c,-a/b\\.c@-O3 ; \
          |  c.c@-w
          |""".stripMargin
      )
      val rules = Descriptor.load(file).get.perFileOptions
      assertEquals(
        Seq("a/.*[.]c,-a/b\\.c@-O3", "c.c@-w"),
        rules.map(_.rule)
      )
      def optionsFor(path: String) =
        PerFileOptions.optionsFor(rules, dir, dir.resolve(path))
      assertEquals(Nil, optionsFor("a/b.c"))
      assertEquals(Seq("-O3"), optionsFor("a/bc.c"))
    } finally IO.deleteRecursive(dir)
  }
}
