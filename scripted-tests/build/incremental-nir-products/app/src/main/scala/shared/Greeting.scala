package shared

import scala.scalanative.reflect.annotation.EnableReflectiveInstantiation

@EnableReflectiveInstantiation
class Greeting() {
  def this(value: String) = this()
}

@EnableReflectiveInstantiation
object Greeting {
  private val greeting: () => String = () => "from deleted app source"
  def text: String = greeting()
}

// Scala 3 emits a companion of this class, but only as NIR
class GreetingWithLazyVal {
  lazy val text: String = Greeting.text
}
