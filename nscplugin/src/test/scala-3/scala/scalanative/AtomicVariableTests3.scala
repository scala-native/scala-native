package scala.scalanative

import org.junit.Test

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
}
