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

  @Test def castToSameType(): Unit = NIRCompiler(
    _.compile(
      """
        |import scala.scalanative.concurrent.atomic.*
        |class Foo { var value = 0; def f = value.asInstanceOf[Int].atomic.fetchAdd(1) }
        |""".stripMargin
    )
  )

  @Test def opaqueAliases(): Unit = {
    def compile(body: String): Unit = NIRCompiler(
      _.compile(
        s"""
           |import scala.scalanative.concurrent.atomic.*
           |import scala.scalanative.concurrent.AtomicInt
           |object Mask {
           |  opaque type Handle = AtomicInt
           |  opaque type Nested = Handle
           |  def of(a: AtomicInt): Handle = a
           |  def nested(a: AtomicInt): Nested = a
           |  extension (h: Handle) def get: Int = h.load()
           |}
           |class Foo { var value = 0; $body }
           |""".stripMargin
      )
    )
    def assertError(expected: String)(body: String): Unit = {
      val error = assertThrows(
        body,
        classOf[CompilationFailedException],
        () => compile(body)
      )
      assertTrue(error.getMessage, error.getMessage.contains(expected))
    }
    compile("def f = { val h = Mask.of(value.atomic); Mask.get(h) }")
    assertError("cannot be stored in")(
      "val h: Mask.Handle = Mask.of(value.atomic)"
    )
    assertError("cannot be stored in")(
      "val h: Mask.Nested = Mask.nested(value.atomic)"
    )
    assertError("cannot be captured")(
      "def f = { val h = Mask.of(value.atomic); () => Mask.get(h) }"
    )
  }
}
