package scala.scalanative.junit.plugin

import dotty.tools.dotc.core.Contexts._
import dotty.tools.dotc.core.Symbols._

private[plugin] object ZincProducts {
  // The JVM backend reports all class files to Zinc
  def registerModule(moduleClass: ClassSymbol)(using Context): Unit = ()
}
