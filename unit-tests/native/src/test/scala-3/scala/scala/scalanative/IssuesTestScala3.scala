package scala.scalanative

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scalanative.unsafe._
import scalanative.unsigned._

class IssuesTestScala3 {
  @Test def issue2485(): Unit = {
    import scala.scalanative.issue2485.*
    import types.MyEnum

    assertEquals(Tag.materializeIntTag, summon[Tag[MyEnum]])
    // Check if compiles
    CFuncPtr1.fromScalaFunction[MyEnum, MyEnum] { a => a }
  }

  @Test def issue3063(): Unit = {
    import scala.scalanative.issue3063.types.*
    val ctx: Ptr[mu_Context] = stackalloc()
    // Check links
    (!ctx).text_width = CFuncPtr2.fromScalaFunction { (_, _) => 0 }
  }

  @Test def i3231(): Unit = {
    import issue3231.*
    val buff: Ptr[CChar] = stackalloc[CChar](128)
    functions.test(buff, c"%d %d %d", -1, 1, 42)
    assertEquals("-1 1 42", fromCString(buff))
  }

  // Fails with AbstractMethodError on the JVM
  @Test def samInheritingFromUnrelatedTraits(): Unit = {
    import unrelatedSamParents.*

    val function: FunctionFirst = () => "function"
    assertEquals("function", function())
    assertEquals("function", (function: () => AnyRef)())
    assertEquals("function", (function: StringFunction)())

    val functionLast: FunctionLast = () => "functionLast"
    assertEquals("functionLast", (functionLast: () => String)())
    assertEquals("functionLast", (functionLast: StringFunction)())

    val indirect: Indirect = () => "indirect"
    assertEquals("indirect", (indirect: () => AnyRef)())
    assertEquals("indirect", (indirect: StringFunction)())

    val param: Param = (s: String) => s
    assertEquals("param", (param: Show[String]).show("param"))
    assertEquals("param", (param: ShowString).show("param"))

    val int: IntFirst = () => 42
    assertEquals(42, (int: Getter[Int]).get())
    assertEquals(42, (int: IntGetter).get())

    val intLast: IntLast = () => 42
    assertEquals(42, (intLast: Getter[Int]).get())
    assertEquals(42, (intLast: IntGetter).get())
  }

  @Test def valueClassSamInheritingFromUnrelatedTraits(): Unit = {
    import unrelatedSamParents.*
    val offset = "capture".length()

    val result: VCFirst = () => new VC(42)
    assertEquals(42, (result: Getter[VC]).get().i)
    assertEquals(42, (result: VCGetter).get().i)

    val resultLast: VCLast = () => new VC(offset)
    assertEquals(7, (resultLast: Getter[VC]).get().i)
    assertEquals(7, (resultLast: VCGetter).get().i)

    val param: VCParamFirst = (vc: VC) => s"$offset ${vc.i}"
    assertEquals("7 42", (param: Show[VC]).show(new VC(42)))
    assertEquals("7 42", (param: ShowVC).show(new VC(42)))

    val paramLast: VCParamLast = (vc: VC) => s"$offset ${vc.i}"
    assertEquals("7 42", (paramLast: Show[VC]).show(new VC(42)))
    assertEquals("7 42", (paramLast: ShowVC).show(new VC(42)))
  }

  @Test def unitAndNullSamInheritingFromUnrelatedTraits(): Unit = {
    import unrelatedSamParents.*

    var calls = 0
    val unit: UnitFirst = () => calls += 1
    assertEquals((), (unit: Getter[Unit]).get())
    (unit: UnitGetter).get()
    assertEquals(2, calls)

    val nullResult: FunctionFirst = () => null
    assertNull((nullResult: () => AnyRef)())
    assertNull((nullResult: StringFunction)())
  }

  @Test def referenceValueClassSamInheritingFromUnrelatedTraits(): Unit = {
    import unrelatedSamParents.*

    val result: RefVCFirst = () => new RefVC("a")
    assertEquals("a", (result: Getter[RefVC]).get().s)
    assertEquals("a", (result: RefVCGetter).get().s)

    val nullResult: RefVCFirst = () => new RefVC(null)
    assertNull((nullResult: Getter[RefVC]).get().s)
    assertNull((nullResult: RefVCGetter).get().s)

    val param: RefVCParamFirst = (vc: RefVC) => vc.s
    assertEquals("a", (param: Show[RefVC]).show(new RefVC("a")))
    assertEquals("a", (param: ShowRefVC).show(new RefVC("a")))
    assertNull((param: Show[RefVC]).show(new RefVC(null)))
    assertNull((param: ShowRefVC).show(new RefVC(null)))
  }

  @Test def throwingSamInheritingFromUnrelatedTraits(): Unit = {
    import unrelatedSamParents.*
    def fail(): Nothing = throw new IllegalStateException()
    def assertFails(fn: () => Any): Unit =
      assertThrows(classOf[IllegalStateException], fn())

    val int: IntFirst = () => fail()
    assertFails(() => (int: Getter[Int]).get())
    assertFails(() => (int: IntGetter).get())

    val getter: IntGetter = () => fail()
    assertFails(() => getter.get())

    val vc: VCFirst = () => fail()
    assertFails(() => (vc: Getter[VC]).get().i)
    assertFails(() => (vc: VCGetter).get().i)
  }
}

object unrelatedSamParents:
  trait StringFunction { def apply(): String }
  trait FunctionFirst extends (() => AnyRef) with StringFunction
  trait FunctionLast extends StringFunction with (() => String)
  trait Indirect extends FunctionFirst

  trait Show[A] { def show(a: A): String }
  trait ShowString { def show(s: String): String }
  trait Param extends Show[String] with ShowString

  trait Getter[A] { def get(): A }
  trait IntGetter { def get(): Int }
  trait IntFirst extends IntGetter with Getter[Int]
  trait IntLast extends Getter[Int] with IntGetter

  final class VC(val i: Int) extends AnyVal
  trait VCGetter { def get(): VC }
  trait VCFirst extends VCGetter with Getter[VC]
  trait VCLast extends Getter[VC] with VCGetter
  trait ShowVC { def show(vc: VC): String }
  trait VCParamFirst extends ShowVC with Show[VC]
  trait VCParamLast extends Show[VC] with ShowVC

  trait UnitGetter { def get(): Unit }
  trait UnitFirst extends UnitGetter with Getter[Unit]

  final class RefVC(val s: String) extends AnyVal
  trait RefVCGetter { def get(): RefVC }
  trait RefVCFirst extends RefVCGetter with Getter[RefVC]
  trait ShowRefVC { def show(vc: RefVC): String }
  trait RefVCParamFirst extends ShowRefVC with Show[RefVC]
end unrelatedSamParents

object issue2485:
  object types:
    opaque type MyEnum = Int
    object MyEnum:
      given Tag[MyEnum] = Tag.materializeIntTag
end issue2485

object issue3063:
  object types:
    opaque type mu_Font = Ptr[Byte]
    object mu_Font:
      given Tag[mu_Font] = Tag.Ptr(Tag.Byte)

    opaque type mu_Context = Ptr[Byte]
    object mu_Context:
      given Tag[mu_Context] = Tag.Ptr(Tag.Byte)
      extension (struct: mu_Context)
        def text_width: CFuncPtr2[mu_Font, CString, CInt] = ???
        def text_width_=(value: CFuncPtr2[mu_Font, CString, CInt]): Unit = ()

object issue3231:
  @extern object extern_functions:
    @name("sprintf")
    def test(buffer: CString, format: CString, args: Any*): CInt = extern

  object functions:
    export extern_functions.test // should compile
