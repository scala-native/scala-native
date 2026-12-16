package scala.scalanative.nir

import org.junit.Assert._
import org.junit.Test

class ShowSuite {
  @Test def escapesNewLinesInStrings(): Unit = {
    def show(s: String) = Show(Val.String(s))
    assertEquals("\"\\nb\"", show("\nb"))
    assertEquals("\"a\\nb\"", show("a\nb"))
    assertEquals("\"$\\n\"", show("$\n"))
    assertEquals("\"\uD83D\uDE00\\n\"", show("\uD83D\uDE00\n"))
  }
}
