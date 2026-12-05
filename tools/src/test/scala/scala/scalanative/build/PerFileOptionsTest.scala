package scala.scalanative.build

import java.nio.file.Files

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
      rules(0).toString()
    )
    assertEquals(
      "platform/posix/libunwind/.*,-.*\\.S@-fno-lto,-O1",
      rules(1).toString()
    )
  }

  @Test def matchesWholeRelativePath(): Unit = {
    def optionsFor(path: String) = PerFileOptions.optionsFor(rules, path)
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
        rules.map(_.toString())
      )
      assertEquals(Nil, PerFileOptions.optionsFor(rules, "a/b.c"))
      assertEquals(Seq("-O3"), PerFileOptions.optionsFor(rules, "a/bc.c"))
    } finally IO.deleteRecursive(dir)
  }
}
