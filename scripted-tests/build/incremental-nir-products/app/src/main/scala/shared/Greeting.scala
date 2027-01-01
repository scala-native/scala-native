package shared

import scala.scalanative.reflect.annotation.EnableReflectiveInstantiation
import scala.scalanative.unsafe._

@EnableReflectiveInstantiation
class Greeting() {
  def this(value: String) = this()
}

@EnableReflectiveInstantiation
object Greeting {
  private val greeting: () => String = () => "from deleted app source"
  // Encoded as an anonymous class
  private val increment: CFuncPtr1[CInt, CInt] = (n: CInt) => n + 1
  def text: String = {
    assert(increment(1) == 2)
    greeting()
  }
}

// Scala 3 emits a companion of this class, but only as NIR
class GreetingWithLazyVal {
  lazy val text: String = Greeting.text
}
