package scala.issues

import org.junit.Assert._
import org.junit.Test

class Scala3IssuesTest:

  // Test itself does not have a large value, it does however assert that
  // usage of macros in the code, does not break compiler plugin
  @Test def canUseMacros(): Unit = {
    val result = Macros.test("foo")
    assertEquals(List(1, 2, 3), result)
  }

  @Test def test_Issue803(): Unit = {
    val x1: String = null
    var x2: String = "right"
    assertTrue(x1 + x2 == "nullright")

    val x3: String = "left"
    val x4: String = null
    assertTrue(x3 + x4 == "leftnull")

    val x5: AnyRef = new { override def toString = "custom" }
    val x6: String = null
    assertEquals("customnull", x5.toString + x6)

    val x7: String = null
    val x8: AnyRef = new { override def toString = "custom" }
    assertEquals("nullcustom", x7 + x8)

    val x9: String = null
    val x10: String = null
    assertEquals("nullnull", x9 + x10)

    // This syntax operation does not compile in Scala 3
    // When using `toString` on null it might throw NullPointerException
    // val x11: AnyRef = null
    // val x12: String = null
    // assertEquals("nullnull", x11 + x12)

    val x13: String = null
    val x14: AnyRef = null
    assertEquals("nullnull", x13 + x14)
  }

  @Test def issue2484(): Unit = {
    import scala.issues.issue2484.*
    assertEquals(
      5,
      CallByNeed.instance.map(CallByNeed(2))(_ + 3).value
    )
  }

  @Test def issue2543(): Unit = {
    import scala.reflect.Selectable.reflectiveSelectable
    def collectionClassName(i: Iterable[_]): String =
      i.asInstanceOf[{ def collectionClassName: String }].collectionClassName

    assertEquals("List", collectionClassName(List(1, 2, 3)))
  }

  @Test def issue2715(): Unit = {
    import reflect.Selectable.reflectiveSelectable
    class Foo {
      def bar(i: Int): String = (2 * i).toString
      def baz(i: Integer): String = (2 * i.intValue()).toString()
    }
    type Qux = {
      def bar(i: Int): String
      def baz(i: Integer): String
    }
    val z: Any = if true then new Foo else new AnyRef
    val q: Qux = z.asInstanceOf[Qux]
    assertEquals("42", q.bar(21))
    assertEquals("42", q.baz(21))
  }

  @Test def issue3014(): Unit = {
    import scala.issues.issue3014._
    def useUnit(unit: TimeUnit): Long = {
      // Was throwing `MatchError` when calling `toNanos`
      unit.toNanos(1L)
    }

    assertEquals(1L, useUnit(TimeUnit.Nanos))
    assertThrows(classOf[NullPointerException], () => useUnit(null))
  }

  // Issue #4747: Union type discrimination lost when one if-branch returns Unit
  @Test def issue4747(): Unit = {
    type Error = Throwable

    inline def matchParameter[E <: Throwable](value: E | Unit): String =
      value match
        case _: Unit => "unit"
        case e: E    => "error"

    def produceUnion(valid: Boolean): Error | Unit =
      if valid then () else new RuntimeException("boom")

    inline def matchInternalCall(valid: Boolean): String =
      produceUnion(valid) match
        case _: Unit      => "unit"
        case _: Throwable => "error"

    // Union value passed as parameter
    val unitVal: Error | Unit = ()
    val errorVal: Error | Unit = new RuntimeException("boom")
    assertEquals("unit", matchParameter(unitVal))
    assertEquals("error", matchParameter(errorVal))

    // Union value from internal call
    // This was incorrectly returning "unit" for both cases
    assertEquals("unit", matchInternalCall(true))
    assertEquals("error", matchInternalCall(false))
  }

  @Test def issue5721(): Unit = {
    import scala.issues.issue5721.*
    def call(f: Base[String]): String = f.apply("x")
    val plain: Base[String] = (s: String) => "plain " + s
    assertEquals("plain x", call(plain))
    val narrowed: Narrowed = (s: String) => "narrowed " + s
    assertEquals("narrowed x", call(narrowed))

    val narrowedInt: NarrowedInt = (i: Int) => s"int $i"
    assertEquals("int 1", (narrowedInt: Base[Int]).apply(1))

    val narrowedResult: NarrowedResult = () => "result"
    assertEquals("result", (narrowedResult: Producer).get())

    val narrowedIntResult: NarrowedIntResult = () => 42
    assertEquals(42, (narrowedIntResult: Getter[Int]).get())

    val narrowedVC: NarrowedValueClass = (v: VC) => v.i + 1
    assertEquals(43, (narrowedVC: Base2[VC]).apply(new VC(42)))

    val narrowedVCResult: NarrowedValueClassResult = () => new VC(42)
    assertEquals(42, (narrowedVCResult: Getter[VC]).get().i)

    val narrowedFn: NarrowedFunction = (s: String) => s.toUpperCase()
    val fn: java.util.function.Function[String, String] = narrowedFn
    assertEquals("ABC", fn.apply("abc"))
  }

  @Test def test_dottyIssue2337(): Unit = {
    import dottyIssue2337.*
    val foo = new Foo[Int]
    assertSame(foo, foo.viaDefine)
    assertSame(foo, (foo: Super1[Int]).viaSuper1)
    assertSame(foo, (foo: Super2[Int]).viaSuper2)
  }

  // Bridges must not replace overloads with the same erased parameters
  @Test def bridgesOfErasedOverloads(): Unit = {
    import erasedOverloads.*
    val cls = new Cls
    assertEquals("Base", cls.map(_._1))
    assertEquals("Pairs", cls.map(identity).name)

    val lambda: Lambda = () => 1
    assertEquals("Base", lambda.map(_._1))
    assertEquals("Pairs", lambda.map(identity).name)

    val seqMap = scala.collection.immutable.SeqMap("a" -> 1)
    assertEquals(List("a"), seqMap.map(_._1).toList)
    assertEquals(List("a"), seqMap.flatMap(x => List(x._1)).toList)
    assertEquals(List("a"), seqMap.collect { case (k, _) => k }.toList)
  }

end Scala3IssuesTest

private object erasedOverloads {
  class Result(val name: String)
  trait Once[A] {
    def map[B](f: A => B): AnyRef
  }
  trait Base[A] extends Once[A] {
    def map[B](f: A => B): AnyRef = "Base"
  }
  trait Pairs[K, V] extends Base[(K, V)] {
    def map[K2, V2](f: ((K, V)) => (K2, V2)): Result = new Result("Pairs")
  }
  class Cls extends Pairs[String, Int]
  trait Lambda extends Pairs[String, Int] { def get(): Int }
}

private object dottyIssue2337 {
  trait Define[A] {
    protected def coll: Define[A]
    def viaDefine = coll
  }
  trait Iterable[A] extends Define[A] {
    protected def coll: this.type = this
  }
  trait Seq[A] extends Iterable[A]

  trait Super1[A] {
    protected def coll: Iterable[A]
    def viaSuper1 = coll
  }
  trait Super2[A] extends Super1[A] {
    override protected def coll: Seq[A]
    def viaSuper2 = coll
  }
  class Foo[T] extends Seq[T] with Super2[T]
}

private object issue2484 {
  final class CallByNeed[A] private (private var eval: () => A) {
    lazy val value: A = {
      val value0 = eval()
      eval = null
      value0
    }
  }

  object CallByNeed {
    def apply[A](a: => A): CallByNeed[A] = new CallByNeed[A](() => a)
    implicit val instance: Functor[CallByNeed] = new Functor[CallByNeed] {
      def map[A, B](fa: CallByNeed[A])(f: A => B) = CallByNeed(f(fa.value))
    }
  }

  trait Functor[F[_]] {
    def map[A, B](fa: F[A])(f: A => B): F[B]
  }
}

private object issue3014 {
  enum TimeUnit {
    case Millis
    case Nanos

    def toNanos(value: Long): Long = this match {
      case Millis => value * 1000000
      case Nanos  => value
    }
  }
}

private object issue5721 {
  trait Base[A] { def apply(a: A): String }
  trait Narrowed extends Base[String] { override def apply(s: String): String }
  trait NarrowedInt extends Base[Int] { override def apply(i: Int): String }

  trait Producer { def get(): AnyRef }
  trait NarrowedResult extends Producer { override def get(): String }

  trait Getter[A] { def get(): A }
  trait NarrowedIntResult extends Getter[Int] { override def get(): Int }

  final class VC(val i: Int) extends AnyVal
  trait Base2[A] { def apply(a: A): Int }
  trait NarrowedValueClass extends Base2[VC] { override def apply(v: VC): Int }
  trait NarrowedValueClassResult extends Getter[VC] {
    override def get(): VC
  }

  trait NarrowedFunction extends java.util.function.Function[String, String] {
    override def apply(s: String): String
  }
}
