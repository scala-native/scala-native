package scala.scalanative

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.api.CompilationFailedException
import scala.scalanative.linker.compileAndLoad
import scala.scalanative.nir._

class AtomicFieldUpdaterTests {
  private def compile(
      source: String,
      options: Array[String] = Array.empty
  ): Unit =
    try NIRCompiler(_.compile(source.stripMargin, options))
    catch {
      case ex: CompilationFailedException =>
        fail(s"Failed to compile source: $ex")
    }

  private def compilationError(
      source: String,
      options: Array[String] = Array.empty
  ): String =
    assertThrows(
      classOf[CompilationFailedException],
      () => NIRCompiler(_.compile(source.stripMargin, options))
    ).getMessage()

  @Test def bindsAllUpdaterKinds(): Unit = compile(
    """|
       |import java.util.concurrent.atomic._
       |
       |class Target {
       |  @volatile var intValue: Int = 0
       |  @volatile var longValue: Long = 0L
       |  @volatile var refValue: String = null
       |  @volatile var boxedInt: java.lang.Integer = null
       |
       |  val ints = AtomicIntegerFieldUpdater.newUpdater(classOf[Target], "intValue")
       |  val longs = AtomicLongFieldUpdater.newUpdater(classOf[Target], "longValue")
       |  val refs = AtomicReferenceFieldUpdater.newUpdater(
       |    classOf[Target], classOf[String], "refValue"
       |  )
       |  val boxedInts = AtomicReferenceFieldUpdater.newUpdater(
       |    classOf[Target], classOf[java.lang.Integer], "boxedInt"
       |  )
       |  val wildcardRefs = AtomicReferenceFieldUpdater.newUpdater(
       |    classOf[Target], (classOf[String]: Class[?]), "refValue"
       |  )
       |}
       |"""
  )

  @Test def acceptsStaticallyTypedGetClassReceivers(): Unit = compile(
    """|
       |import java.util.concurrent.atomic.AtomicIntegerFieldUpdater
       |
       |class Target {
       |  @volatile protected var value: Int = 0
       |  val fromThis = AtomicIntegerFieldUpdater.newUpdater(this.getClass, "value")
       |  def fromVariable = {
       |    val target: Target = this
       |    AtomicIntegerFieldUpdater.newUpdater(target.getClass, "value")
       |  }
       |}
       |class Child extends Target {
       |  val fromSuper = AtomicIntegerFieldUpdater.newUpdater(super.getClass, "value")
       |}
       |"""
  )

  @Test def acceptsPrivateFieldsFromTheirOwner(): Unit = compile(
    """|
       |import java.util.concurrent.atomic.AtomicReferenceFieldUpdater
       |
       |class Target {
       |  @volatile private var value: AnyRef = null
       |  def current: AnyRef = value
       |  val updater = AtomicReferenceFieldUpdater.newUpdater(
       |    classOf[Target], classOf[AnyRef], "value"
       |  )
       |}
       |"""
  )

  @Test def acceptsWildcardedReferenceFields(): Unit = compile(
    """|
       |import java.util.concurrent.atomic.AtomicReferenceFieldUpdater
       |
       |class Node[A <: AnyRef] {
       |  @volatile var next: Node[A] = null
       |  @volatile var elem: A = null.asInstanceOf[A]
       |}
       |class UnboundedNode[A] {
       |  @volatile var elem: A = null.asInstanceOf[A]
       |}
       |class SubNode extends Node[String]
       |object Node {
       |  val updater = AtomicReferenceFieldUpdater.newUpdater[Node[?], Node[?]](
       |    classOf[Node[?]], classOf[Node[?]], "next"
       |  )
       |  val rawElemUpdater = AtomicReferenceFieldUpdater.newUpdater(
       |    classOf[Node[?]], classOf[AnyRef], "elem"
       |  )
       |  val unboundedElemUpdater = AtomicReferenceFieldUpdater.newUpdater(
       |    classOf[UnboundedNode[?]], classOf[AnyRef], "elem"
       |  )
       |  val subElemUpdater: AtomicReferenceFieldUpdater[SubNode, String] =
       |    AtomicReferenceFieldUpdater.newUpdater(
       |      classOf[Node[?]].asInstanceOf[Class[SubNode]],
       |      classOf[AnyRef].asInstanceOf[Class[String]],
       |      "elem"
       |    )
       |  val subNextUpdater: AtomicReferenceFieldUpdater[SubNode, Node[String]] =
       |    AtomicReferenceFieldUpdater.newUpdater(
       |      classOf[Node[?]].asInstanceOf[Class[SubNode]],
       |      classOf[Node[?]].asInstanceOf[Class[Node[String]]],
       |      "next"
       |    )
       |}
       |"""
  )

  @Test def acceptsObjectUpdatersOfFieldsErasedToObject(): Unit = {
    compile(
      """|
         |import java.util.concurrent.atomic.AtomicReferenceFieldUpdater
         |
         |class Target {
         |  @volatile var any: Any = null
         |  @volatile var anyVal: AnyVal = 0
         |  val anys = AtomicReferenceFieldUpdater.newUpdater(
         |    classOf[Target], classOf[AnyRef], "any"
         |  )
         |  val anyVals = AtomicReferenceFieldUpdater.newUpdater(
         |    classOf[Target], classOf[AnyRef], "anyVal"
         |  )
         |}
         |"""
    )
    if (scala.util.Properties.versionNumberString.startsWith("3.")) {
      compile(
        """|
           |import java.util.concurrent.atomic.AtomicReferenceFieldUpdater
           |
           |class Target[A <: Matchable] {
           |  @volatile var union: Int | String = 0
           |  @volatile var matchable: Matchable = 0
           |  @volatile var elem: A = null.asInstanceOf[A]
           |}
           |object Target {
           |  val unions = AtomicReferenceFieldUpdater.newUpdater(
           |    classOf[Target[?]], classOf[AnyRef], "union"
           |  )
           |  val matchables = AtomicReferenceFieldUpdater.newUpdater(
           |    classOf[Target[?]], classOf[AnyRef], "matchable"
           |  )
           |  val elems = AtomicReferenceFieldUpdater.newUpdater(
           |    classOf[Target[?]], classOf[AnyRef], "elem"
           |  )
           |}
           |"""
      )
    }
  }

  @Test def acceptsArraysOfWildcardedElements(): Unit = compile(
    """|
       |import java.util.concurrent.atomic.AtomicReferenceFieldUpdater
       |
       |class Node[A <: AnyRef]
       |class Table[A <: AnyRef] {
       |  @volatile var nodes: Array[Node[A]] = null
       |  @volatile var nested: Array[Array[Node[A]]] = null
       |}
       |object Table {
       |  val nodes = AtomicReferenceFieldUpdater.newUpdater(
       |    classOf[Table[?]], classOf[Array[Node[?]]], "nodes"
       |  )
       |  val nested = AtomicReferenceFieldUpdater.newUpdater(
       |    classOf[Table[?]], classOf[Array[Array[Node[?]]]], "nested"
       |  )
       |}
       |"""
  )

  // Like the JVM, an uncast class literal only has to name the class of the
  // field, not its exact generic type.
  @Test def acceptsUncastLiteralsOfTheFieldClass(): Unit = {
    compile(
      """|
         |import java.lang.ref.WeakReference
         |import java.util.concurrent.atomic.AtomicReferenceFieldUpdater
         |
         |class Node[A] {
         |  @volatile var next: Node[A] = null
         |  @volatile var ref: WeakReference[Option[A]] = null
         |  @volatile var callback: A => Unit = null
         |  @volatile var callbacks: List[A => Unit] = Nil
         |  @volatile var lists: Array[List[String]] = null
         |}
         |object Node {
         |  val next = AtomicReferenceFieldUpdater.newUpdater(
         |    classOf[Node[?]], classOf[Node[Any]], "next"
         |  )
         |  val ref = AtomicReferenceFieldUpdater.newUpdater(
         |    classOf[Node[?]], classOf[WeakReference[Option[?]]], "ref"
         |  )
         |  val callback = AtomicReferenceFieldUpdater.newUpdater(
         |    classOf[Node[?]], classOf[Any => Unit], "callback"
         |  )
         |  val callbacks = AtomicReferenceFieldUpdater.newUpdater(
         |    classOf[Node[?]], classOf[List[Any => Unit]], "callbacks"
         |  )
         |  val lists = AtomicReferenceFieldUpdater.newUpdater(
         |    classOf[Node[?]], classOf[Array[List[Integer]]], "lists"
         |  )
         |}
         |"""
    )
    if (scala.util.Properties.versionNumberString.startsWith("3."))
      compile(
        """|
           |import java.util.concurrent.atomic.AtomicReferenceFieldUpdater
           |
           |object Types {
           |  opaque type Name = String
           |  def name(value: String): Name = value
           |}
           |class Target {
           |  @volatile var name: Types.Name = Types.name("a")
           |  @volatile var values: IArray[String] = IArray("a")
           |  val names = AtomicReferenceFieldUpdater.newUpdater(
           |    classOf[Target], classOf[String], "name"
           |  )
           |  val arrays = AtomicReferenceFieldUpdater.newUpdater(
           |    classOf[Target], classOf[Array[String]], "values"
           |  )
           |}
           |"""
      )
    else
      compile(
        """|
           |import java.util.concurrent.atomic.AtomicReferenceFieldUpdater
           |
           |class Name(val value: String) extends AnyVal
           |class Target {
           |  @volatile var name: Name = new Name("a")
           |  val names = AtomicReferenceFieldUpdater.newUpdater(
           |    classOf[Target], classOf[String], "name"
           |  )
           |}
           |"""
      )
  }

  @Test def acceptsCastClassLiteralsForGenericContainers(): Unit = compile(
    """|
       |import java.util.concurrent.atomic._
       |
       |class Cell[A <: AnyRef] {
       |  @volatile var next: Cell[A] = null
       |  @volatile var elem: A = null.asInstanceOf[A]
       |  @volatile var count: Int = 0
       |}
       |object Cell {
       |  def nextUpdater[A <: AnyRef]: AtomicReferenceFieldUpdater[Cell[A], Cell[A]] =
       |    AtomicReferenceFieldUpdater.newUpdater(
       |      classOf[Cell[?]].asInstanceOf[Class[Cell[A]]],
       |      classOf[Cell[?]].asInstanceOf[Class[Cell[A]]],
       |      "next"
       |    )
       |  def elemUpdater[A <: AnyRef]: AtomicReferenceFieldUpdater[Cell[A], A] =
       |    AtomicReferenceFieldUpdater.newUpdater(
       |      classOf[Cell[?]].asInstanceOf[Class[Cell[A]]],
       |      classOf[AnyRef].asInstanceOf[Class[A]],
       |      "elem"
       |    )
       |  def countUpdater[A <: AnyRef]: AtomicIntegerFieldUpdater[Cell[A]] =
       |    AtomicIntegerFieldUpdater.newUpdater(
       |      classOf[Cell[?]].asInstanceOf[Class[Cell[A]]],
       |      "count"
       |    )
       |}
       |"""
  )

  @Test def acceptsTypePreservingClassCasts(): Unit = compile(
    """|
       |import java.util.concurrent.atomic.AtomicReferenceFieldUpdater
       |
       |class Node[A <: AnyRef] {
       |  @volatile var next: Node[A] = null
       |  @volatile var elem: A = null.asInstanceOf[A]
       |}
       |object Node {
       |  val castTargetElemUpdater = AtomicReferenceFieldUpdater.newUpdater(
       |    classOf[Node[?]].asInstanceOf[Class[Node[?]]], classOf[AnyRef], "elem"
       |  )
       |  val castValueElemUpdater = AtomicReferenceFieldUpdater.newUpdater(
       |    classOf[Node[?]], classOf[AnyRef].asInstanceOf[Class[AnyRef]], "elem"
       |  )
       |  val castNextUpdater = AtomicReferenceFieldUpdater.newUpdater(
       |    classOf[Node[?]].asInstanceOf[Class[Node[?]]],
       |    classOf[Node[?]].asInstanceOf[Class[Node[?]]],
       |    "next"
       |  )
       |}
       |"""
  )

  @Test def acceptsGetClassReceiversOfGenericClasses(): Unit = compile(
    """|
       |import java.util.concurrent.atomic.AtomicReferenceFieldUpdater
       |
       |class Node[A <: AnyRef] {
       |  @volatile var next: Node[A] = null
       |  @volatile var elem: A = null.asInstanceOf[A]
       |  def fromThisElem =
       |    AtomicReferenceFieldUpdater.newUpdater(this.getClass, classOf[AnyRef], "elem")
       |  def fromThisNext =
       |    AtomicReferenceFieldUpdater.newUpdater(this.getClass, classOf[Node[?]], "next")
       |  def fromCastThisElem = AtomicReferenceFieldUpdater.newUpdater(
       |    getClass.asInstanceOf[Class[Node[A]]], classOf[AnyRef], "elem"
       |  )
       |  def fromCastThisNext = AtomicReferenceFieldUpdater.newUpdater(
       |    getClass.asInstanceOf[Class[Node[A]]], classOf[Node[?]], "next"
       |  )
       |}
       |object Node {
       |  def fromVariable(node: Node[?]) =
       |    AtomicReferenceFieldUpdater.newUpdater(node.getClass, classOf[AnyRef], "elem")
       |}
       |"""
  )

  @Test def compilesWithExplicitNulls(): Unit = {
    if (scala.util.Properties.versionNumberString.startsWith("3.")) {
      compile(
        """|
           |import java.util.concurrent.atomic._
           |
           |final class Box[K, V] {
           |  @volatile var intValue: Int = 0
           |  @volatile var longValue: Long = 0L
           |  @volatile private var root: AnyRef = new Object
           |  @volatile var label: String | Null = null
           |
           |  val ints = AtomicIntegerFieldUpdater.newUpdater(classOf[Box[K, V]], "intValue")
           |  val longs = AtomicLongFieldUpdater.newUpdater(classOf[Box[K, V]], "longValue")
           |  val rootUpdater: AtomicReferenceFieldUpdater[Box[K, V], AnyRef] | Null =
           |    AtomicReferenceFieldUpdater.newUpdater(
           |      classOf[Box[K, V]], classOf[AnyRef], "root"
           |    )
           |  val labelUpdater: AtomicReferenceFieldUpdater[Box[K, V], String | Null] =
           |    AtomicReferenceFieldUpdater.newUpdater(
           |      classOf[Box[K, V]],
           |      classOf[String].asInstanceOf[Class[String | Null]],
           |      "label"
           |    )
           |}
           |""",
        Array("-Yexplicit-nulls")
      )
    }
  }

  @Test def linksUpdaterFactory(): Unit =
    compileAndLoad(
      "UpdaterFactory.scala" ->
        """|
           |import java.util.concurrent.atomic.AtomicIntegerFieldUpdater
           |class Target { @volatile var value = 0 }
           |object UpdaterFactory {
           |  val updater = AtomicIntegerFieldUpdater.newUpdater(
           |    classOf[Target], "value"
           |  )
           |}
           |""".stripMargin
    )(_ => ())

  @Test def emitsFacadeCallInsteadOfUpdaterSubclass(): Unit =
    compileAndLoad(
      "Updater.scala" ->
        """|
           |import java.util.concurrent.atomic.AtomicIntegerFieldUpdater
           |class Target {
           |  @volatile var value: Int = 0
           |  val updater = AtomicIntegerFieldUpdater.newUpdater(classOf[Target], "value")
           |}
           |""".stripMargin
    ) { defns =>
      val bindings = defns.collect {
        case cls: Defn.Class
            if cls.name.show.contains("$AtomicFieldBinding$") =>
          cls
      }
      assertEquals(0, bindings.size)
      assertFalse(
        defns
          .collect { case cls: Defn.Class => cls }
          .exists(
            _.parent.exists(
              _.show.startsWith("java.util.concurrent.atomic.Atomic")
            )
          )
      )
    }

  @Test def fieldBindingsReturnRawPointersWithoutBoxing(): Unit =
    compileAndLoad(
      "UpdaterBindings.scala" ->
        """|
           |import java.util.concurrent.atomic._
           |class Target {
           |  @volatile var intValue: Int = 0
           |  @volatile var longValue: Long = 0L
           |  @volatile var refValue: String = null
           |  val ints = AtomicIntegerFieldUpdater.newUpdater(classOf[Target], "intValue")
           |  val longs = AtomicLongFieldUpdater.newUpdater(classOf[Target], "longValue")
           |  val refs = AtomicReferenceFieldUpdater.newUpdater(
           |    classOf[Target], classOf[String], "refValue"
           |  )
           |}
           |""".stripMargin
    ) { defns =>
      val FieldBinding =
        "scala.scalanative.runtime.NativeVarHandle$FieldBinding"
      val bindings = scala.scalanative.linker
        .lambdaOps(defns)
        .collect {
          case op if op.desc.traits.exists(_.id == FieldBinding) =>
            op.impl.name
        }
        .toSet
      assertEquals(
        "one FieldBinding lambda for each updater",
        3,
        bindings.size
      )
      val methods = defns.collect {
        case d: Defn.Define if bindings.contains(d.name) => d
      }
      assertEquals(3, methods.size)
      methods.foreach { method =>
        assertEquals(Type.Ptr, method.ty.ret)
      }
      val targetMethods = defns.collect {
        case d: Defn.Define if d.name.top.id == "Target" => d
      }
      val fieldOps = targetMethods.flatMap(_.insts.collect {
        case Inst.Let(_, Op.Field(_, field), _) => field
      })
      assertEquals(
        "each updater must emit a direct Op.Field raw pointer",
        3,
        fieldOps.distinct.size
      )
      targetMethods.foreach { method =>
        assertFalse(
          s"${method.name.show} must not box the pointer or call fromRawPtr",
          method.insts.exists {
            case Inst.Let(_, _: Op.Box, _) => true
            case Inst.Let(
                  _,
                  Op.Call(_, Val.Global(callee: Global.Member, _), _),
                  _
                ) =>
              val name = callee.sig.unmangled.show
              name.contains("fromRawPtr") || name.contains("boxToPtr")
            case _ => false
          }
        )
      }
    }

  @Test def rejectsInvalidDeclarations(): Unit = {
    def errorFor(field: String, updater: String) = compilationError(
      s"""|
          |import java.util.concurrent.atomic._
          |class Target {
          |  $field
          |  val updater = $updater
          |}
          |"""
    )

    val cases = Seq(
      errorFor(
        "@volatile var value: Int = 0",
        "AtomicIntegerFieldUpdater.newUpdater(classOf[Target], \"missing\")"
      ) -> "does not contain field missing",
      errorFor(
        "var value: Int = 0",
        "AtomicIntegerFieldUpdater.newUpdater(classOf[Target], \"value\")"
      ) -> "requires a volatile mutable field value",
      errorFor(
        "@volatile val value: Int = 0",
        "AtomicIntegerFieldUpdater.newUpdater(classOf[Target], \"value\")"
      ) -> "volatile",
      errorFor(
        "@volatile var value: Long = 0L",
        "AtomicIntegerFieldUpdater.newUpdater(classOf[Target], \"value\")"
      ) -> "type does not match field value",
      errorFor(
        "@volatile var value: String = null",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[Object], \"value\")"
      ) -> "type does not match field value",
      errorFor(
        "@volatile var value: Object = null",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[String].asInstanceOf[Class[Object]], \"value\")"
      ) -> "type does not match field value",
      errorFor(
        "@volatile var value: String = null",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[String].asInstanceOf[Class[Object]], \"value\")"
      ) -> "type does not match field value",
      errorFor(
        "@volatile var value: String = null; def bad[A <: AnyRef] = AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[String].asInstanceOf[Class[A]], \"value\")",
        "bad[Object]"
      ) -> "type does not match field value",
      errorFor(
        "@volatile var value: String = null",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[String].asInstanceOf[Class[? >: Object]], \"value\")"
      ) -> "type does not match field value",
      errorFor(
        "trait ValueBase; class ValueSub extends ValueBase; @volatile var value: ValueBase = null; def bad[A <: ValueBase] = AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[ValueBase].asInstanceOf[Class[A]], \"value\")",
        "bad[ValueSub]"
      ) -> "type does not match field value",
      errorFor(
        "@volatile var value: List[String] = Nil",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[List[?]].asInstanceOf[Class[List[Integer]]], \"value\")"
      ) -> "type does not match field value",
      errorFor(
        "@volatile var value: List[String] = Nil",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[List[?]].asInstanceOf[Class[? <: List[Integer]]], \"value\")"
      ) -> "type does not match field value",
      errorFor(
        "@volatile var value: List[String] = Nil",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[List[?]].asInstanceOf[Class[? >: List[Integer]]], \"value\")"
      ) -> "type does not match field value",
      errorFor(
        "@volatile var value: Array[Int] = null",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], new Array[Object](0).getClass, \"value\")"
      ) -> "type does not match field value",
      errorFor(
        "@volatile var value: Array[List[String]] = null",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[Array[List[?]]].asInstanceOf[Class[? <: Array[List[?]]]], \"value\")"
      ) -> "type does not match field value",
      errorFor(
        "class Cell[A <: AnyRef] { @volatile var elem: A = null.asInstanceOf[A] }; def bad[A <: AnyRef, B <: AnyRef] = AtomicReferenceFieldUpdater.newUpdater(classOf[Cell[?]].asInstanceOf[Class[Cell[A]]], classOf[AnyRef].asInstanceOf[Class[B]], \"elem\")",
        "bad[String, Integer]"
      ) -> "type does not match field elem",
      errorFor(
        "class Cell[A <: AnyRef] { @volatile var elem: A = null.asInstanceOf[A] }; def bad[A <: AnyRef] = AtomicReferenceFieldUpdater.newUpdater(classOf[Cell[?]].asInstanceOf[Class[Cell[A]]], classOf[AnyRef], \"elem\")",
        "bad[String]"
      ) -> "type does not match field elem",
      errorFor(
        "@volatile var value: Int = 0; val name = \"value\"",
        "AtomicIntegerFieldUpdater.newUpdater(classOf[Target], name)"
      ) -> "field name must be a literal string",
      errorFor(
        "@volatile var value: String = null; val cls = classOf[String]",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], cls, \"value\")"
      ) -> "value class must be a literal",
      errorFor(
        "@volatile var value: String = null; val cls: Any = classOf[String]",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], cls.asInstanceOf[Class[String]], \"value\")"
      ) -> "value class must be a literal",
      errorFor(
        "@volatile var value: Object = null; val v: Object = \"x\"",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], v.getClass.asInstanceOf[Class[Object]], \"value\")"
      ) -> "value class must be a literal",
      errorFor(
        "@volatile var value: Int = 0",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[Int].asInstanceOf[Class[AnyRef]], \"value\")"
      ) -> "requires a reference type for field value",
      errorFor(
        "@volatile var value: Long = 0L",
        "AtomicReferenceFieldUpdater.newUpdater(classOf[Target], classOf[Long].asInstanceOf[Class[AnyRef]], \"value\")"
      ) -> "requires a reference type for field value",
      errorFor(
        "@volatile var value: Int = 0",
        "AtomicIntegerFieldUpdater.newUpdater(classOf[Int].asInstanceOf[Class[Target]], \"value\")"
      ) -> "target class must be a reference type",
      errorFor(
        "@volatile var value: Int = 0; val cls = classOf[Target]",
        "AtomicIntegerFieldUpdater.newUpdater(cls, \"value\")"
      ) -> "class must be a literal classOf[T] expression"
    )
    cases.foreach {
      case (actual, expected) =>
        assertTrue(actual, actual.contains(expected))
    }
  }

  // The field holds the underlying String, so an updater of the boxed value class
  // would store an object of another class in it.
  @Test def rejectsValueClassUpdaters(): Unit =
    Seq("classOf[Name]", "classOf[String].asInstanceOf[Class[Name]]").foreach {
      valueClass =>
        val error = compilationError(
          s"""|
              |import java.util.concurrent.atomic.AtomicReferenceFieldUpdater
              |class Name(val value: String) extends AnyVal
              |class Target {
              |  @volatile var name: Name = new Name("a")
              |  val updater = AtomicReferenceFieldUpdater.newUpdater(
              |    classOf[Target], $valueClass, "name"
              |  )
              |}
              |"""
        )
        assertTrue(error, error.contains("field name"))
    }

  // Issue #5586
  @Test def resolvesFieldsOfSeparatelyCompiledClass(): Unit = {
    def defns(files: Array[java.nio.file.Path]): Seq[Defn] =
      scala.scalanative.util.Scope { implicit scope =>
        files.toSeq.filter(_.toString.endsWith(".nir")).flatMap { file =>
          val directory =
            scala.scalanative.io.VirtualDirectory.real(file.getParent)
          serialization.deserializeBinary(directory, file.getFileName)
        }
      }
    val ownerDir =
      java.nio.file.Files.createTempDirectory("atomic-field-updater-owner")
    val ownerFields = defns(
      NIRCompiler(ownerDir)(
        _.compile(
          """|package updaters
             |class Owner {
             |  @volatile var publicValue: Int = 0
             |  @volatile private[updaters] var packageValue: Long = 0L
             |  @volatile protected var protectedValue: String = null
             |}
             |object Owner {
             |  @volatile var publicValue: Int = 0
             |}
             |""".stripMargin
        )
      )
    ).collect {
      case field: Defn.Var
          if field.name.owner == Global.Top("updaters.Owner") =>
        field.name
    }
    assertEquals(ownerFields.mkString("\n"), 3, ownerFields.size)

    val classpath = sys.props("scalanative.nativeruntime.cp") +
      java.io.File.pathSeparator + ownerDir.toAbsolutePath
    val usedFields = defns(
      try
        NIRCompiler(
          _.compile(
            """|package updaters
               |import java.util.concurrent.atomic._
               |class Caller {
               |  val ints = AtomicIntegerFieldUpdater.newUpdater(classOf[Owner], "publicValue")
               |  val longs = AtomicLongFieldUpdater.newUpdater(classOf[Owner], "packageValue")
               |}
               |class Sub extends Owner {
               |  val refs = AtomicReferenceFieldUpdater.newUpdater(
               |    classOf[Owner], classOf[String], "protectedValue"
               |  )
               |}
               |""".stripMargin,
            Array("-classpath", classpath)
          )
        )
      catch {
        case ex: CompilationFailedException =>
          throw new AssertionError(s"Failed to compile source: $ex")
      }
    ).collect { case method: Defn.Define => method }
      .flatMap(_.insts.collect {
        case Inst.Let(_, Op.Field(_, field), _) =>
          field
      })
    assertEquals(ownerFields.toSet, usedFields.toSet)
  }

  @Test def rejectsFieldOfCompanionObject(): Unit = {
    val error = compilationError(
      """|
         |import java.util.concurrent.atomic.AtomicIntegerFieldUpdater
         |class Target
         |object Target {
         |  @volatile var value: Int = 0
         |  val updater = AtomicIntegerFieldUpdater.newUpdater(classOf[Target], "value")
         |}
         |"""
    )
    assertTrue(error, error.contains("does not contain field value"))
  }

  @Test def rejectsInaccessibleField(): Unit = {
    val error = compilationError(
      """|
         |import java.util.concurrent.atomic.AtomicIntegerFieldUpdater
         |class Target { @volatile private var value: Int = 0 }
         |object Use {
         |  val updater = AtomicIntegerFieldUpdater.newUpdater(classOf[Target], "value")
         |}
         |"""
    )
    assertFalse(error.isEmpty)
  }

  @Test def rejectsWidenedTargetClassCast(): Unit = {
    val error = compilationError(
      """|
         |import java.util.concurrent.atomic.AtomicIntegerFieldUpdater
         |class Base
         |class Sub extends Base {
         |  @volatile var subOnly: Int = 0
         |}
         |object Use {
         |  val u: AtomicIntegerFieldUpdater[Base] =
         |    AtomicIntegerFieldUpdater.newUpdater(
         |      classOf[Sub].asInstanceOf[Class[Base]], "subOnly"
         |    )
         |}
         |"""
    )
    assertTrue(error, error.contains("does not conform to"))
  }

  @Test def preservesSideEffectsOfClassTokenExpressions(): Unit = {
    compileAndLoad(
      "UpdaterSideEffects.scala" ->
        """|
           |import java.util.concurrent.atomic._
           |class Target {
           |  @volatile var intValue: Int = 0
           |  @volatile var refValue: String = ""
           |}
           |object UpdaterSideEffects {
           |  @noinline def makeTarget(): Target = new Target
           |  @noinline def makeValue(): String = ""
           |  def build() = AtomicReferenceFieldUpdater.newUpdater(
           |    makeTarget().getClass.asInstanceOf[Class[Target]],
           |    makeValue().getClass.asInstanceOf[Class[String]],
           |    "refValue"
           |  )
           |}
           |""".stripMargin
    ) { defns =>
      val buildMethod = defns
        .collectFirst {
          case d: Defn.Define
              if d.name.top.id == "UpdaterSideEffects$" &&
                d.name.sig.unmangled.show.contains("build") =>
            d
        }
        .getOrElse(
          throw new AssertionError("Missing UpdaterSideEffects$.build")
        )
      val callees = buildMethod.insts.collect {
        case Inst.Let(_, Op.Method(_, sig), _) =>
          sig.unmangled.show
        case Inst.Let(_, Op.Call(_, Val.Global(m: Global.Member, _), _), _) =>
          m.sig.unmangled.show
      }
      assertEquals(
        s"expected single makeTarget call in $callees",
        1,
        callees.count(_.contains("makeTarget"))
      )
      assertEquals(
        s"expected single makeValue call in $callees",
        1,
        callees.count(_.contains("makeValue"))
      )
      assertEquals(
        s"expected single createReferenceFieldUpdater call in $callees",
        1,
        callees.count(_.contains("createReferenceFieldUpdater"))
      )
      val targetIdx = callees.indexWhere(_.contains("makeTarget"))
      val valueIdx = callees.indexWhere(_.contains("makeValue"))
      val createIdx =
        callees.indexWhere(_.contains("createReferenceFieldUpdater"))
      assertTrue(s"expected makeTarget call in $callees", targetIdx >= 0)
      assertTrue(s"expected makeValue call in $callees", valueIdx > targetIdx)
      assertTrue(
        s"expected createReferenceFieldUpdater after token evaluation in $callees",
        createIdx > valueIdx
      )
    }

    if (scala.util.Properties.versionNumberString.startsWith("3.")) {
      compileAndLoad(
        "InlineTokenSideEffects.scala" ->
          """|
             |import java.util.concurrent.atomic.AtomicIntegerFieldUpdater
             |class Target { @volatile var intValue: Int = 0 }
             |object InlineTokenSideEffects {
             |  @noinline def makeTarget(): Target = new Target
             |  inline def token = makeTarget().getClass
             |  def build() = AtomicIntegerFieldUpdater.newUpdater(token, "intValue")
             |}
             |""".stripMargin
      ) { defns =>
        val buildMethod = defns
          .collectFirst {
            case d: Defn.Define
                if d.name.top.id == "InlineTokenSideEffects$" &&
                  d.name.sig.unmangled.show.contains("build") =>
              d
          }
          .getOrElse(
            throw new AssertionError("Missing InlineTokenSideEffects$.build")
          )
        val callees = buildMethod.insts.collect {
          case Inst.Let(_, Op.Method(_, sig), _) =>
            sig.unmangled.show
          case Inst.Let(
                _,
                Op.Call(_, Val.Global(m: Global.Member, _), _),
                _
              ) =>
            m.sig.unmangled.show
        }
        assertEquals(
          s"expected single inlined makeTarget call in $callees",
          1,
          callees.count(_.contains("makeTarget"))
        )
        assertEquals(
          s"expected single createIntegerFieldUpdater call in $callees",
          1,
          callees.count(_.contains("createIntegerFieldUpdater"))
        )
        val targetIdx = callees.indexWhere(_.contains("makeTarget"))
        val createIdx =
          callees.indexWhere(_.contains("createIntegerFieldUpdater"))
        assertTrue(
          s"expected inlined makeTarget call in $callees",
          targetIdx >= 0
        )
        assertTrue(
          s"expected createIntegerFieldUpdater after makeTarget in $callees",
          createIdx > targetIdx
        )
      }
    }
  }

  @Test def rejectsStaticField(): Unit = {
    if (scala.util.Properties.versionNumberString.startsWith("3.")) {
      val error = compilationError(
        """|
           |import java.util.concurrent.atomic.AtomicIntegerFieldUpdater
           |import scala.annotation.static
           |class Target
           |object Target {
           |  @static @volatile var value: Int = 0
           |  val updater = AtomicIntegerFieldUpdater.newUpdater(
           |    classOf[Target], "value"
           |  )
           |}
           |"""
      )
      assertTrue(error, error.contains("cannot target static field value"))
    }
  }
}
