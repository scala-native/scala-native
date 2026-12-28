package scala.scalanative

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.api.CompilationFailedException
import scala.scalanative.buildinfo.ScalaNativeBuildInfo.scalaVersion

class AtomicVariableTests {
  private val Imports =
    """|import scala.scalanative.concurrent.{AtomicInt, AtomicRef}
       |import scala.scalanative.concurrent.atomic._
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
       |  var char = 'a'
       |  def next() = hidden.atomic.fetchAdd(1) + this.local.atomic.fetchAdd(1L)
       |  def closure = () => ref.atomic.compareAndSet("", "a")
       |  class Inner { def set() = hidden.atomic.store(1, MemoryOrder.Release) }
       |}
       |object Global { var count = 0; def add() = count.atomic.fetchAdd(1) }
       |object Test {
       |  def foo: Foo = new Foo(1)
       |  def param = foo.param.atomic.exchange(1)
       |  def char: Char = foo.char.atomic.compareAndExchange('a', 'b')
       |  def inherited: String = foo.inherited.atomic.load()
       |  def global = Global.count.atomic.load(MemoryOrder.Relaxed)
       |  class Box[T](var value: T)
       |  def generic(b: Box[String]) = b.value.atomic.compareAndSet("a", "b")
       |  class Alias { type T = Int; var value: T = 0; def f = value.atomic.fetchAdd(1) }
       |  def named = foo.param.atomic.compareAndSet(expected = 1, value = 2)
       |}"""
  )

  @Test def wildcards(): Unit = compile(
    """|class Foo[T] { @volatile var next: Foo[_] = _ }
       |object Test {
       |  def field(foo: Foo[_], to: Foo[_]) = AtomicRefSyntax[Foo[_]](foo.next).atomic.compareAndSet(to, null)
       |  def load(foo: Foo[_]): Foo[_] = foo.next.atomic.load()
       |  def array(a: Array[Foo[_]], to: Foo[_]) = AtomicRefSyntax[Foo[_]](a(0)).atomic.exchange(to)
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

  @Test def stored(): Unit = compile(
    """|object Test {
       |  class Foo { var value = 0; var ref = "" }
       |  def local(foo: Foo) = { val a = foo.value.atomic; a.load() + a.fetchAdd(1) }
       |  def reassigned(a: Array[Int]) = { var x = a(0).atomic; x.load(); x = a(1).atomic; x.load() }
       |  def location(a: Array[String], i: Int) = a(i).atomic
       |  def helper(a: AtomicRef[String], v: String) = while (!a.weakCompareAndSet(a.load(), v)) ()
       |  def use(foo: Foo, a: Array[String]) = { helper(foo.ref.atomic, "a"); location(a, 1).load() }
       |  def pointer(p: Ptr[Int]) = { val a: AtomicInt = (!p).atomic; if (a.load() == 0) a else (!(p + 1)).atomic }
       |  def matched(foo: Foo) = foo.value.atomic match { case a => a.load() }
       |  def inClosure(foo: Foo) = () => { val a = foo.value.atomic; a.load() }
       |  def named(foo: Foo) = foo.value.atomic.compareAndSet(value = 2, expected = 1)
       |  val initializer = { val a = new Foo().value.atomic; a.load() }
       |}"""
  )

  @Test def captured(): Unit = Seq(
    "def f = { val a = value.atomic; () => a.load() }",
    "def f = { val a = value.atomic; def g = a.load(); g }",
    "def f = { val a = value.atomic; new Runnable { def run() = a.store(1) } }",
    "def f = { val a = value.atomic; Option(1).getOrElse(a.load()) }",
    "def f = { val a = value.atomic; Seq(1).map(_ + a.load()) }",
    "def f = { val a = value.atomic; lazy val b = () => a.load(); b() }",
    "def f = value.atomic match { case a => () => a.load() }",
    "def f(a: AtomicInt) = () => a.load()"
  ).foreach { body =>
    assertError("cannot be captured")(s"class Foo { var value = 0; $body }")
  }

  // Rejected by the compiler, the check sees the reference first
  @Test def capturedBeforeDefinition(): Unit = assertError("forward reference")(
    """|class Foo {
       |  var value = 0
       |  def f = { def g() = a.load(); val a: AtomicInt = value.atomic; () => g() }
       |}"""
  )

  @Test def storedInHeap(): Unit = {
    Seq(
      "class Foo { var value = 0; val a = value.atomic }",
      "class Foo { var value = 0; lazy val a = value.atomic }",
      "class Foo(a: AtomicInt) { def f = a.load() }",
      "case class Foo(a: AtomicInt)",
      "trait Foo { val a: AtomicInt }",
      "object Foo { var a: AtomicInt = _ }",
      "class Foo { var value = 0; def f = { lazy val a = value.atomic; a.load() } }"
    ).foreach(assertError("cannot be stored in")(_))
    Seq(
      "List(value.atomic)",
      "(value.atomic, 1)",
      "println(value.atomic)",
      "() => value.atomic",
      "{ val a = value.atomic; Array(a) }",
      "{ val a: Any = value.atomic; a }"
    ).foreach { body =>
      assertError("cannot be boxed")(
        s"class Foo { var value = 0; def f = $body }"
      )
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
    for (tpe <- Seq("Int", "Boolean", "Long"))
      assertError("it is boxed there")(
        s"""|class Box[T](var value: T)
            |object Test { def f(b: Box[$tpe]) = b.value.atomic.load() }"""
      )
    assertError("it is boxed there")(
      """|class Box[T](var value: T)
         |class IntBox extends Box[Int](0) { def f = value.atomic.fetchAdd(1) }"""
    )
    assertError("not supported on the value of a")(
      "class Foo { def f(p: Ptr[CFuncPtr0[Int]]) = (!p).atomic.load() }"
    )
    assertError("not supported on the value of a")(
      "class Foo { def f[T <: AnyRef: Tag](p: Ptr[T]) = (!p).atomic.load() }"
    )
  }

  @Test def raw(): Unit =
    for (tpe <- Seq("RawPtr", "RawSize"))
      assertError("an internal primitive")(
        s"class Foo { var value: $tpe = _; def f = value.atomic.load() }"
      )

  // Converted explicitly, the wider type would allow to store any object
  @Test def exactType(): Unit = assertError("on a variable of type")(
    """|object Foo {
       |  var value = "a"
       |  def f = AtomicRefSyntax[Object](value).atomic.store(new Object)
       |}"""
  )

  @Test def cast(): Unit = Seq(
    (
      "Long",
      "Byte"
    ) -> "def f(a: Array[Byte]) = a(0).asInstanceOf[Long].atomic.store(0L)",
    (
      "Int",
      "Any"
    ) -> "def f(a: Array[Any]) = a(0).asInstanceOf[Int].atomic.store(0)",
    (
      "scala.scalanative.unsigned.UInt",
      "Any"
    ) -> "def f(a: Array[Any]) = a(0).asInstanceOf[UInt].atomic.load()",
    (
      "Int",
      "Byte"
    ) -> "def f(p: Ptr[Byte]) = (!p).asInstanceOf[Int].atomic.store(0)",
    (
      "Int",
      "Any"
    ) -> "var value: Any = 0; def f = value.asInstanceOf[Int].atomic.store(0)"
  ).foreach {
    case ((to, from), body) =>
      // Scala 2 does not look through the cast
      val expected =
        if (scalaVersion.startsWith("2.")) "Atomic operations need a variable"
        else s"Atomic operations of $to on a variable of type $from"
      assertError(expected)(s"class Foo { $body }")
  }

  @Test def notConverted(): Unit = assertError("need a variable")(
    "class Foo { var value = 0; def f = { val l = AtomicIntSyntax(value); l.atomic.load() } }"
  )
}
