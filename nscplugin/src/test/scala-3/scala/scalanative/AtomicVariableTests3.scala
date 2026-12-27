package scala.scalanative

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.api.CompilationFailedException

class AtomicVariableTests3 {
  @Test def wildcards(): Unit = NIRCompiler(
    _.compile(
      """
        |import scala.scalanative.concurrent.atomic.*
        |class Foo[T] { @volatile var next: Foo[?] = null }
        |object Test {
        |  def field(foo: Foo[?], to: Foo[?]) = foo.next.atomic.compareAndSet(to, null)
        |  def exchange(foo: Foo[?]): Foo[?] = foo.next.atomic.exchange(null)
        |  def array(a: Array[Foo[?]], to: Foo[?]) = a(0).atomic.compareAndSet(to, null)
        |}""".stripMargin
    )
  )

  // Typed as the expected type, which would allow to store any object
  @Test def exactType(): Unit = {
    val error = assertThrows(
      classOf[CompilationFailedException],
      () =>
        NIRCompiler(
          _.compile(
            """
              |import scala.scalanative.concurrent.atomic.*
              |import scala.scalanative.concurrent.AtomicRef
              |class Foo { var value = "a"; def f = { val a: AtomicRef[Object] = value.atomic; a.load() } }
              |""".stripMargin
          )
        )
    )
    assertTrue(
      error.getMessage,
      error.getMessage.contains("on a variable of type")
    )
  }
}
