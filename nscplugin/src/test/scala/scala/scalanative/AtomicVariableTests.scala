package scala.scalanative

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.api.CompilationFailedException

class AtomicVariableTests {
  private val Imports =
    """|import scala.scalanative.concurrent.atomic._
       |import scala.scalanative.unsafe._
       |import scala.scalanative.unsigned._
       |import scala.scalanative.runtime.{RawPtr, RawSize}
       |""".stripMargin

  private def compile(source: String): Unit =
    try NIRCompiler(_.compile(Imports + source.stripMargin))
    catch {
      case ex: CompilationFailedException =>
        fail(s"Failed to compile source: $ex")
    }

  private def assertError(expected: String)(source: String): Unit = {
    val message = assertThrows(
      s"compiled: $source",
      classOf[CompilationFailedException],
      () => NIRCompiler(_.compile(Imports + source.stripMargin))
    ).getMessage()
    assertTrue(s"$message\nin: $source", message.contains(expected))
  }

  @Test def fields(): Unit = compile(
    """|class Base[T <: AnyRef] { @volatile var inherited: T = _ }
       |class Foo(var param: Int) extends Base[String] {
       |  @volatile private var hidden = 0
       |  private[this] var local = 0L
       |  protected var ref: String = ""
       |  var raw: RawPtr = _
       |  var size: RawSize = _
       |  var char = 'a'
       |  def next() = hidden.atomic.fetchAdd(1) + this.local.atomic.fetchAdd(1L)
       |  def closure = () => ref.atomic.compareAndSet("", "a")
       |  def raws() = { raw.atomic.load(); size.atomic.load() }
       |  class Inner { def set() = hidden.atomic.store(1, MemoryOrder.Release) }
       |}
       |object Global { var count = 0; def add() = count.atomic.fetchAdd(1) }
       |object Test {
       |  def foo: Foo = new Foo(1)
       |  def param = foo.param.atomic.exchange(1)
       |  def char: Char = foo.char.atomic.compareAndExchange('a', 'b')
       |  def inherited: String = foo.inherited.atomic.load()
       |  def global = Global.count.atomic.load(MemoryOrder.Relaxed)
       |  def named = foo.param.atomic.compareAndSet(expected = 1, value = 2)
       |}"""
  )

  @Test def wildcards(): Unit = compile(
    """|class Foo[T] { @volatile var next: Foo[_] = _ }
       |object Test {
       |  def field(foo: Foo[_], to: Foo[_]) = RefLocation[Foo[_]](foo.next).atomic.compareAndSet(to, null)
       |  def load(foo: Foo[_]): Foo[_] = foo.next.atomic.load()
       |  def array(a: Array[Foo[_]], to: Foo[_]) = RefLocation[Foo[_]](a(0)).atomic.exchange(to)
       |}"""
  )

  @Test def arrays(): Unit = compile(
    """|object Test {
       |  def ints(a: Array[Int], i: Int) = a(i).atomic.fetchAdd(1)
       |  def bytes(a: Array[Byte], i: Int): Byte = a(i + 1).atomic.fetchOr(1)
       |  def refs(a: Array[String], i: Int): String = a(i).atomic.load()
       |  def generic[T <: AnyRef](a: Array[T], v: T): T = a(0).atomic.exchange(v)
       |  def nested(a: Array[Array[Int]]) = a(0).atomic.store(null)
       |}"""
  )

  @Test def pointers(): Unit = compile(
    """|object Test {
       |  def int(p: Ptr[Int]) = (!p).atomic.fetchAdd(1)
       |  def cint(p: Ptr[CInt]): CInt = (!p).atomic.load()
       |  def long(p: Ptr[CLong]): CLong = (!p).atomic.load()
       |  def uint(p: Ptr[UInt]): UInt = (!p).atomic.fetchAdd(1.toUInt)
       |  def size(p: Ptr[CSize]): CSize = (!p).atomic.fetchSub(1.toUSize)
       |  def ptr(p: Ptr[Ptr[Byte]]): Ptr[Byte] = (!p).atomic.exchange(null)
       |  def string(p: CString) = (!(p + 1)).atomic.load()
       |  def ref(p: Ptr[String]): String = (!p).atomic.load()
       |}"""
  )

  @Test def notVariables(): Unit = {
    assertError("value is immutable")(
      "class Foo { val value = 0; def f = value.atomic.load() }"
    )
    assertError("value is immutable")(
      "class Foo { lazy val value = 0; def f = value.atomic.load() }"
    )
    assertError("need a variable")(
      "class Foo { def value = 0; def f = value.atomic.load() }"
    )
    assertError("need a variable")(
      "class Foo { var value = 0; def f = (value + 1).atomic.load() }"
    )
    assertError("local variable value")(
      "class Foo { def f = { var value = 0; value.atomic.load() } }"
    )
    assertError("need a variable")(
      "class Foo { def f(value: Int) = value.atomic.load() }"
    )
    assertError("member of trait Foo")(
      "trait Foo { var value = 0; def f = value.atomic.load() }"
    )
    assertError("member of class Foo")(
      "abstract class Foo { var value: Int; def f = value.atomic.load() }"
    )
    assertError("use a pointer to value")(
      "@extern object Foo { var value: CInt = extern }; object Test { def f = Foo.value.atomic.load() }"
    )
  }

  @Test def notFollowedByOperation(): Unit = {
    val message = "must be directly followed by an operation"
    Seq(
      "def f = { val a = value.atomic; a.load() }",
      "def f = value.atomic",
      "def f = println(value.atomic)"
    ).foreach { body =>
      assertError(message)(s"class Foo { var value = 0; $body }")
    }
  }

  @Test def boxed(): Unit = {
    for (tpe <- Seq("UInt", "USize", "Size", "Ptr[Int]", "CFuncPtr0[Int]")) {
      assertError("it is boxed there")(
        s"class Foo { var value: $tpe = _; def f = value.atomic.load() }"
      )
      assertError("it is boxed there")(
        s"class Foo { def f(a: Array[$tpe]) = a(0).atomic.load() }"
      )
    }
    assertError("not supported on the value of a")(
      "class Foo { def f(p: Ptr[CFuncPtr0[Int]]) = (!p).atomic.load() }"
    )
    assertError("not supported on the value of a")(
      "class Foo { def f[T <: AnyRef: Tag](p: Ptr[T]) = (!p).atomic.load() }"
    )
  }

  // Converted explicitly, the wider type would allow to store any object
  @Test def exactType(): Unit = assertError("on a variable of type")(
    """|object Foo {
       |  var value = "a"
       |  def f = RefLocation[Object](value).atomic.store(new Object)
       |}"""
  )
}
