package scala.scalanative
package linker

import scala.util._

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.OptimizerSpec
import scala.scalanative.build.{Config, NativeConfig}

class LinktimeConditionsSpec extends OptimizerSpec {

  val entry = "Main"
  val module = "Main$"
  private val props =
    s"""|package scala.scalanative
        |import scala.scalanative.unsafe.{resolvedAtLinktime, resolved}
        |
        |object linktime {
        |  @resolvedAtLinktime("int")
        |  final def int: Int = resolved
        |
        |  @resolvedAtLinktime("bool")
        |  final def bool: Boolean = resolved
        |
        |  @resolvedAtLinktime("welcomeMessage")
        |  final def welcomeMessage: String = resolved
        |
        |  @resolvedAtLinktime("decimalSeparator")
        |  def decimalSeparator: Char = resolved
        |  @resolvedAtLinktime("float")
        |  def float: Float = resolved
        |
        |  object inner{
        |    @resolvedAtLinktime("inner.countFrom")
        |    def countFrom: Long = resolved
        |
        |    @resolvedAtLinktime("secret.performance.multiplier")
        |    def performanceMultiplier: Double = resolved
        |  }
        |}
        |""".stripMargin

  val allPropsUsage =
    s"""|
        |import scala.scalanative.linktime
        |object Main {
        |  def main(args: Array[String]): Unit = {
        |    linktime.int
        |    linktime.bool
        |    linktime.welcomeMessage
        |    linktime.decimalSeparator
        |    linktime.float
        |    linktime.inner.countFrom
        |    linktime.inner.performanceMultiplier
        |  }
        |}""".stripMargin

  case class Entry[T](propertyName: String, value: T, linktimeValue: nir.Val)

  val ignoredPropertiesNames = {
    val linktimeInfo = "scala.scalanative.meta.linktimeinfo"
    Set(
      s"$linktimeInfo.enabledSanitizer",
      s"$linktimeInfo.is32BitPlatform",
      s"$linktimeInfo.isMultithreadingEnabled",
      s"$linktimeInfo.isCompactObjectHeadersEnabled",
      s"$linktimeInfo.isWeakReferenceSupported",
      s"$linktimeInfo.target.arch",
      s"$linktimeInfo.target.vendor",
      s"$linktimeInfo.target.os",
      s"$linktimeInfo.target.env",
      s"$linktimeInfo.garbageCollector",
      s"$linktimeInfo.gc.isBoehm",
      s"$linktimeInfo.gc.isImmix",
      s"$linktimeInfo.gc.isCommix",
      s"$linktimeInfo.gc.isNone",
      s"$linktimeInfo.contendedPaddingWidth"
    )
  }

  private def isMangledMethod(name: String) = Try(
    nir.Unmangle.unmangleGlobal(name)
  ) match {
    case Success(nir.Global.Member(_, sig)) => sig.isMethod
    case _                                  => false
  }

  // Ignore denylisted linktime properties which are enfored by list of default properties and
  // ignore all evaluated functions using linktime condtions
  def isIgnoredLinktimeProperty(name: String) =
    ignoredPropertiesNames.contains(name) || isMangledMethod(name)

  val defaultEntries = {
    Seq(
      Entry("int", 42, nir.Val.Int(42)),
      Entry("bool", false, nir.Val.False),
      Entry("welcomeMessage", "Hello native", nir.Val.String("Hello native")),
      Entry("float", 3.14f, nir.Val.Float(3.14f)),
      Entry("decimalSeparator", '-', nir.Val.Char('-')),
      Entry("inner.countFrom", 123456L, nir.Val.Long(123456L)),
      Entry("secret.performance.multiplier", 9.99, nir.Val.Double(9.99))
    )
  }
  val defaultEntriesWithExtraComingFromRuntime = defaultEntries ++ Seq(
    Entry(
      "scala.scalanative.meta.linktimeinfo.debugMetadata.generateFunctionSourcePositions",
      false,
      nir.Val.False
    )
  )
  val defaultProperties = defaultEntries.map(e => e.propertyName -> e.value)

  @Test def resolvesLinktimeValues(): Unit = {
    linkWithProps(
      "props.scala" -> props,
      "main.scala" -> allPropsUsage
    )(defaultProperties: _*) { (_, result) =>
      def normalized(seq: Iterable[String]): Set[String] =
        seq.toSet.filterNot(isIgnoredLinktimeProperty)
      shouldContainAll(
        normalized(
          defaultEntriesWithExtraComingFromRuntime.map(_.propertyName)
        ),
        normalized(result.resolvedVals.keys)
      )
    }
  }

  @Test def resolvesFromConfig(): Unit = {
    linkWithProps(
      "props.scala" -> props,
      "main.scala" -> allPropsUsage
    )(defaultProperties: _*) { (_, result) =>
      def normalized(elems: Map[String, nir.Val]): Map[String, nir.Val] =
        elems.filter { case (key, _) => !isIgnoredLinktimeProperty(key) }
      val expected =
        defaultEntriesWithExtraComingFromRuntime.map { e =>
          e.propertyName -> e.linktimeValue
        }
      shouldContainAll(
        normalized(expected.toMap),
        normalized(result.resolvedVals.toMap)
      )
    }
  }

  @Test def resolveSimpleConditions(): Unit = {
    val pathsRange = 1.to(3)
    /* When using normal (runtime) conditions static reachability analysis
     * would report missing stubs in each branch (in this case 3).
     * When using linktime conditions only branch that fulfilled condition
     * would be actually used, others would be discarded and never used/checked.
     * Based on that only 1 unavailable symbol would be reported (from branch that was taken).
     */
    for (n <- pathsRange)
      doesNotLinkWithProps(
        "props.scala" -> props,
        "main.scala" ->
          s"""|
              |import scala.scalanative.linktime
              |object Main {
              |  ${pathStrings(pathsRange)}
              |
              |  def main(args: Array[String]): Unit = {
              |    if(linktime.int == 1) path1()
              |    else if (linktime.int == 2) path2()
              |    else path3()
              |  }
              |}""".stripMargin
      )("int" -> n) {
        case (_, result: ReachabilityAnalysis.Failure) =>
          assertTrue(
            n.toString,
            (result.unreachable.map(_.name).toSet - pathForNumber(n)).isEmpty
          )
      }
  }

  @Test def inequalityComparsion(): Unit = {
    val property = "scala.scalanative.linktime.float"
    val pathsRange = 0.until(6)

    for (n <- pathsRange.init)
      doesNotLinkWithProps(
        "props.scala" -> props,
        "main.scala" ->
          s"""|
              |import scala.scalanative.linktime
              |object Main {
              |  ${pathStrings(pathsRange)}
              |  def main(args: Array[String]): Unit = {
              |    if($property != 0.0f) {
              |       if($property <= 1.0f) path1()
              |       else if($property < 2.9f) path2()
              |       else if($property > 3.9f) path4()
              |       else if($property >= 3.0f) path3()
              |       else () // should be unreachable
              |    } else path0()
              |  }
              |}""".stripMargin
      )("float" -> n.toFloat) {
        case (_, result: ReachabilityAnalysis.Failure) =>
          assertTrue(
            n.toString,
            (result.unreachable.map(_.name).toSet - pathForNumber(n)).isEmpty
          )
      }
  }

  @Test def complexConditions(): Unit = {
    val doubleField = "linktime.inner.performanceMultiplier"
    val longField = "linktime.inner.countFrom"
    val stringField = "stringProp"
    val pathsRange = 1.to(6)
    val compilationUnit = Map(
      "props.scala" -> props,
      "props2.scala" ->
        """|
           |package scala.scalanative
           |object props2{
           |   @scalanative.unsafe.resolvedAtLinktime(withName = "prop.string")
           |   def stringProp: String = scala.scalanative.unsafe.resolved
           |}
           |""".stripMargin,
      "main.scala" ->
        s"""|import scala.scalanative.props2._
            |import scala.scalanative.linktime
            |
            |object Main {
            |  ${pathStrings(pathsRange)}
            |  def main(args: Array[String]): Unit = {
            |    if($doubleField == -1.0 || $stringField == "one" || $longField == 1) path1()
            |     else if($doubleField >= 1 && $longField <= 2 && $stringField == "2") path2()
            |     else if(($doubleField == 3.0 && $longField == 3) || $stringField == "tri") path3()
            |     else if(($stringField != "three" || $longField > 3) && $doubleField <= 4.0) path4()
            |     else if(($stringField != null && $longField < 1234567890) && ($doubleField >= -12345.789 && $doubleField <= 12345.789)) path5()
            |     else path6()
            |  }
            |}""".stripMargin
    )

    val cases: List[((Double, String, Long), Int)] = List(
      (-0.0, "none", 1L) -> 1,
      (1.5, "2", 2L) -> 2,
      (3.0, "tri", -1L) -> 3,
      (3.0, "None", 3L) -> 3,
      (4.0, "four", 4L) -> 4,
      (4.0, "three", 4L) -> 4,
      (5.0, "None", 1234567889L) -> 5,
      (654321.0, "None", 1234567891L) -> 6
    )

    for (((doubleValue, stringValue, longValue), pathNumber) <- cases)
      doesNotLinkWithProps(compilationUnit.toSeq: _*)(
        "secret.performance.multiplier" -> doubleValue,
        "prop.string" -> stringValue,
        "inner.countFrom" -> longValue
      ) {
        case (_, result: ReachabilityAnalysis.Failure) =>
          assertTrue(
            (result.unreachable.map(_.name).toSet -
              pathForNumber(pathNumber)).isEmpty
          )
      }
  }

  @Test def booleanPropertiesInConditions(): Unit = {
    val bool1 = "boolOne"
    val bool2 = "bool2"
    val pathsRange = 1.to(5)

    val cases: List[((Boolean, Boolean), Int)] = List(
      (true, true) -> 1,
      (true, false) -> 2,
      (false, true) -> 3
    )

    val compilationUnit = Map(
      "props.scala" ->
        s"""|
            |package scala.scalanative
            |object props{
            |   @scalanative.unsafe.resolvedAtLinktime(withName = "prop.bool.1")
            |   def $bool1: Boolean = scala.scalanative.unsafe.resolved
            |
            |   @scalanative.unsafe.resolvedAtLinktime(withName = "prop.bool.2")
            |   def $bool2: Boolean = scala.scalanative.unsafe.resolved
            |}""".stripMargin,
      "main.scala" ->
        s"""|
            |import scala.scalanative.props._
            |object Main {
            |
            |  ${pathStrings(pathsRange)}
            |  def main(args: Array[String]): Unit = {
            |    if($bool1 && $bool2 == true) path1()
            |     else if($bool1 && !$bool2) path2()
            |     else if($bool1 == false || $bool2) path3()
            |     else path4()
            |  }
            |}""".stripMargin
    )

    for (((bool1, bool2), pathNumber) <- cases)
      doesNotLinkWithProps(compilationUnit.toSeq: _*)(
        "prop.bool.1" -> bool1,
        "prop.bool.2" -> bool2
      ) {
        case (_, result: ReachabilityAnalysis.Failure) =>
          assertTrue(
            (result.unreachable.map(_.name).toSet -
              pathForNumber(pathNumber)).isEmpty
          )
      }
  }

  @Test def stringPropertiesInBooleanConditions(): Unit = {
    val pathsRange = 1.to(3)
    val compilationUnit = Map(
      "props.scala" -> props,
      "main.scala" ->
        s"""|
            |import scala.scalanative.linktime
            |object Main {
            |  ${pathStrings(pathsRange)}
            |  def main(args: Array[String]): Unit = {
            |    if(linktime.bool && linktime.int > 1) path1()
            |    else if(linktime.bool) path2()
            |    else path3()
            |  }
            |}""".stripMargin
    )
    val cases =
      List(("true", "2") -> 1, ("TRUE", "0") -> 2, ("false", "2") -> 3)
    for (((bool, int), pathNumber) <- cases)
      doesNotLinkWithProps(compilationUnit.toSeq: _*)(
        "bool" -> bool,
        "int" -> int
      ) {
        case (_, result: ReachabilityAnalysis.Failure) =>
          assertEquals(
            Set(pathForNumber(pathNumber)),
            result.unreachable.map(_.name).toSet
          )
      }
  }

  @Test def convertsStringPropertiesToDeclaredType(): Unit = {
    linkWithProps(
      "props.scala" -> props,
      "main.scala" -> allPropsUsage
    )(
      "int" -> "42",
      "bool" -> "true",
      "welcomeMessage" -> "Hello native",
      "float" -> "3.14",
      "decimalSeparator" -> "-",
      "inner.countFrom" -> "123456",
      "secret.performance.multiplier" -> "9.99"
    ) { (_, result) =>
      val expected = Map(
        "int" -> nir.Val.Int(42),
        "bool" -> nir.Val.True,
        "welcomeMessage" -> nir.Val.String("Hello native"),
        "float" -> nir.Val.Float(3.14f),
        "decimalSeparator" -> nir.Val.Char('-'),
        "inner.countFrom" -> nir.Val.Long(123456L),
        "secret.performance.multiplier" -> nir.Val.Double(9.99)
      )
      assertEquals(
        expected,
        result.resolvedVals.toMap.filter {
          case (key, _) => expected.contains(key)
        }
      )
    }
  }

  @Test def stringPropertiesInNumericConditions(): Unit = {
    val long = "linktime.inner.countFrom"
    val double = "linktime.inner.performanceMultiplier"
    val pathsRange = 1.to(3)
    def main(paths: String) =
      s"""|
          |import scala.scalanative.linktime
          |object Main {
          |  $paths
          |  def main(args: Array[String]): Unit = {
          |    if($long == 3 && $double >= 1) path1()
          |    else if($long > 3 || $double == -1.5) path2()
          |    else path3()
          |    println($long)
          |    println($double)
          |  }
          |}""".stripMargin
    val cases = List(("3", "1.5") -> 1, ("4", "0") -> 2, ("1", "-1.5") -> 2)
    for (((longValue, doubleValue), pathNumber) <- cases) {
      val props = Seq(
        "inner.countFrom" -> longValue,
        "secret.performance.multiplier" -> doubleValue
      )
      doesNotLinkWithProps(
        "props.scala" -> this.props,
        "main.scala" -> main(pathStrings(pathsRange))
      )(props: _*) {
        case (_, result: ReachabilityAnalysis.Failure) =>
          assertEquals(
            Set(pathForNumber(pathNumber)),
            result.unreachable.map(_.name).toSet
          )
      }
      val definedPaths =
        pathsRange.map(n => s"def path$n(): Unit = ()").mkString("\n")
      linkWithProps(
        "props.scala" -> this.props,
        "main.scala" -> main(definedPaths)
      )(props: _*) { (_, result) =>
        assertEquals(
          nir.Val.Long(longValue.toLong),
          result.resolvedVals("inner.countFrom")
        )
        assertEquals(
          nir.Val.Double(doubleValue.toDouble),
          result.resolvedVals("secret.performance.multiplier")
        )
      }
    }
  }

  @Test def stringPropertyWithDifferentDeclaredTypes(): Unit = {
    val pathsRange = 1.to(2)
    def sources(paths: String) = Seq(
      "props.scala" ->
        """|package scala.scalanative
           |object props {
           |  @scalanative.unsafe.resolvedAtLinktime("prop")
           |  def asInt: Int = scala.scalanative.unsafe.resolved
           |  @scalanative.unsafe.resolvedAtLinktime("prop")
           |  def asString: String = scala.scalanative.unsafe.resolved
           |  @scalanative.unsafe.resolvedAtLinktime("float")
           |  def float: Float = scala.scalanative.unsafe.resolved
           |}
           |""".stripMargin,
      "main.scala" ->
        s"""|import scala.scalanative.props._
            |object Main {
            |  $paths
            |  def main(args: Array[String]): Unit = {
            |    println(asInt)
            |    println(asString)
            |    if (float < 0.1f) path1() else path2()
            |  }
            |}""".stripMargin
    )
    val props = Seq("prop" -> "42", "float" -> "0.1")
    doesNotLinkWithProps(sources(pathStrings(pathsRange)): _*)(props: _*) {
      case (_, result: ReachabilityAnalysis.Failure) =>
        assertEquals(
          Set(pathForNumber(2)),
          result.unreachable.map(_.name).toSet
        )
    }
    val definedPaths =
      pathsRange.map(n => s"def path$n(): Unit = ()").mkString("\n")
    linkWithProps(sources(definedPaths): _*)(props: _*) { (_, result) =>
      val Props = nir.Global.Top("scala.scalanative.props$")
      def returned(name: String) = result.defns.collectFirst {
        case defn @ nir.Defn.Define(_, nir.Global.Member(Props, sig), _, _, _)
            if sig.unmangled.isInstanceOf[nir.Sig.Method] &&
              sig.unmangled.asInstanceOf[nir.Sig.Method].id == name =>
          defn.insts.collectFirst { case nir.Inst.Ret(v) => v }
      }.flatten
      assertEquals(Some(nir.Val.Int(42)), returned("asInt"))
      assertEquals(Some(nir.Val.String("42")), returned("asString"))
    }
  }

  @Test def keepsFirstTypedValueOfStringProperty(): Unit = {
    val width = "scala.scalanative.meta.linktimeinfo.contendedPaddingWidth"
    linkWithProps(
      "props.scala" ->
        s"""|package scala.scalanative
            |object props {
            |  @scalanative.unsafe.resolvedAtLinktime("$width")
            |  def width: String = scala.scalanative.unsafe.resolved
            |}
            |""".stripMargin,
      "main.scala" ->
        """|import scala.scalanative.props._
           |object Main {
           |  def main(args: Array[String]): Unit = println(width)
           |}""".stripMargin
    )(width -> "128") { (_, result) =>
      assertEquals(nir.Val.Int(128), result.resolvedVals(width))
    }
  }

  @Test def reportsInvalidPropertyUsedByCalculatedValue(): Unit = {
    val ex = assertThrows(
      classOf[LinkingException],
      () =>
        mayLinkWithProps(
          "props.scala" ->
            """|package scala.scalanative
               |object props {
               |  @scalanative.unsafe.resolvedAtLinktime("feature.enabled")
               |  def enabled: Boolean = scala.scalanative.unsafe.resolved
               |  @scalanative.unsafe.resolvedAtLinktime
               |  def isEnabled: String = if (enabled) "on" else "off"
               |}
               |""".stripMargin,
          "main.scala" ->
            """|import scala.scalanative.props._
               |object Main {
               |  def main(args: Array[String]): Unit = println(isEnabled)
               |}""".stripMargin
        )("feature.enabled" -> "yes")((_, _) => ())
    )
    assertTrue(ex.getMessage, ex.getMessage.contains("`feature.enabled`"))
  }

  @Test def failsOnInvalidStringProperty(): Unit = {
    for ((name, value) <- Seq("bool" -> "yes", "int" -> "4.2")) {
      val ex = assertThrows(
        classOf[LinkingException],
        () =>
          mayLinkWithProps(
            "props.scala" -> props,
            "main.scala" -> allPropsUsage
          )((defaultProperties.toMap + (name -> value)).toSeq: _*)((_, _) => ())
      )
      assertTrue(ex.getMessage, ex.getMessage.contains(s"`$name`"))
    }
  }

  @Test def referenceLinktimeConditionAtRuntime(): Unit = {
    linkWithProps(
      "props.scala" ->
        """|package scala.scalanative
           |
           |object props{
           |   @scalanative.unsafe.resolvedAtLinktime("prop")
           |   def linktimeProperty: Boolean = scala.scalanative.unsafe.resolved
           |}
           |""".stripMargin,
      "main.scala" ->
        """|
           |import scala.scalanative.props._
           |object Main {
           |  def main(args: Array[String]): Unit = {
           |    println(linktimeProperty)
           |  }
           |}""".stripMargin
    )("prop" -> true) { (_, result) =>
      assertEquals(nir.Val.True, result.resolvedVals("prop"))
    }
  }

  @Test def inlineLinktimeValue(): Unit = {
    optimizeWithProps(
      "props.scala" ->
        """|package scala.scalanative
           |
           |object props{
           |   @scalanative.unsafe.resolvedAtLinktime("prop")
           |   def linktimeProperty: Boolean = scala.scalanative.unsafe.resolved
           |}
           |""".stripMargin,
      "main.scala" ->
        """|
           |import scala.scalanative.props._
           |object Main {
           |  @scalanative.annotation.alwaysinline
           |  def prop() = linktimeProperty
           |  def main(args: Array[String]): Unit = {
           |    println(prop())
           |  }
           |}""".stripMargin
    )("prop" -> true) { (_, result) =>
      // Check if compiles and does not fail to optimize
      assertTrue(result.isSuccessful)
    }
  }

  @Test def methodsBasedOnLinktimeValues(): Unit = {
    linkWithProps(
      "props.scala" ->
        """|package scala.scalanative
           |
           |object props{
           |   @scalanative.unsafe.resolvedAtLinktime("os")
           |   def os: String = scala.scalanative.unsafe.resolved
           |
           |   @scalanative.unsafe.resolvedAtLinktime
           |   def isWindows: Boolean = os == "windows"
           |
           |   @scalanative.unsafe.resolvedAtLinktime
           |   def isMac: Boolean = {
           |     @scalanative.unsafe.resolvedAtLinktime
           |     def vendor = "apple"
           |
           |     os == "darwin" && vendor == "apple"
           |   }
           |
           |   @scalanative.unsafe.resolvedAtLinktime
           |   def dynLibExt: String =
           |     if(isWindows) ".dll"
           |     else if(isMac) ".dylib"
           |     else ".so"
           |}
           |""".stripMargin,
      "main.scala" ->
        """|
           |import scala.scalanative.props._
           |object Main {
           |  def main(args: Array[String]): Unit = {
           |    println(dynLibExt)
           |  }
           |}""".stripMargin
    )("os" -> "darwin") { (_, result) =>
      val Props = nir.Global.Top("scala.scalanative.props$")
      def calculatedVal(
          name: String,
          ty: nir.Type,
          scope: nir.Sig.Scope = nir.Sig.Scope.Public
      ) = {
        val global = Props.member(nir.Sig.Method(name, Seq(ty), scope))
        val mangled = nir.Mangle(global)
        result.resolvedVals.get(mangled)
      }
      assertEquals(nir.Val.String("darwin"), result.resolvedVals("os"))
      // nested method is defined as private
      assertTrue(
        calculatedVal("vendor$1", nir.Rt.String, nir.Sig.Scope.Private(Props))
          .contains(nir.Val.String("apple"))
      )
      assertTrue(
        calculatedVal("isWindows", nir.Type.Bool).contains(nir.Val.False)
      )
      assertTrue(calculatedVal("isMac", nir.Type.Bool).contains(nir.Val.True))
      assertTrue(
        calculatedVal("dynLibExt", nir.Rt.String)
          .contains(nir.Val.String(".dylib"))
      )
    }
  }

  @Test def runtimeMethodCallingLinktimeMethodSurvivesOptimize(): Unit = {
    val sources = Seq(
      "props.scala" ->
        """|package scala.scalanative
           |
           |object props {
           |  @scalanative.unsafe.resolvedAtLinktime("flagA")
           |  def flagA: Boolean = scala.scalanative.unsafe.resolved
           |
           |  @scalanative.unsafe.resolvedAtLinktime("flagB")
           |  def flagB: Boolean = scala.scalanative.unsafe.resolved
           |}
           |""".stripMargin,
      "main.scala" ->
        """|import scala.scalanative.props
           |
           |class Box(var v: AnyRef) {
           |  @noinline private def flagBBranch(other: AnyRef): Boolean =
           |    other eq null
           |
           |  @noinline private def readVal: AnyRef =
           |    if (props.flagA) null
           |    else v
           |
           |  @noinline final def matches(other: AnyRef): Boolean =
           |    if (props.flagB) flagBBranch(other)
           |    else readVal eq other
           |}
           |
           |object Main {
           |  var escaped: Box = _
           |  def main(args: Array[String]): Unit = {
           |    escaped = new Box(args)
           |    println(escaped.matches(args))
           |  }
           |}
           |""".stripMargin
    )

    val boxCls = nir.Global.Top("Box")
    val matchesName = boxCls.member(
      nir.Sig.Method("matches", Seq(nir.Rt.Object, nir.Type.Bool))
    )
    @scala.annotation.tailrec
    def methodIdOf(sig: nir.Sig.Unmangled): Option[String] = sig match {
      case nir.Sig.Method(id, _, _) => Some(id)
      case nir.Sig.Duplicate(of, _) => methodIdOf(of.unmangled)
      case _                        => None
    }
    def hasBoxMethod(
        result: ReachabilityAnalysis.Result,
        methodId: String
    ): Boolean =
      result.defns.exists {
        case d: nir.Defn.Define =>
          d.name match {
            case nir.Global.Member(`boxCls`, sig) =>
              methodIdOf(sig.unmangled).contains(methodId)
            case _ => false
          }
        case _ => false
      }

    for (flagB <- Seq(false, true)) {
      linkWithProps(sources: _*)("flagA" -> false, "flagB" -> flagB) {
        (_, result) =>
          val matchesDefn = result.defns
            .collectFirst {
              case d: nir.Defn.Define if d.name == matchesName => d
            }
            .getOrElse(
              fail(s"Missing $matchesName").asInstanceOf[nir.Defn.Define]
            )
          assertFalse(
            "partially evaluated runtime method must clear isLinktimeResolved",
            matchesDefn.attrs.isLinktimeResolved
          )
          assertFalse(
            "LinktimeIf must be resolved away in Box.matches",
            matchesDefn.insts.exists(_.isInstanceOf[nir.Inst.LinktimeIf])
          )
          assertEquals(flagB, hasBoxMethod(result, "flagBBranch"))
          assertEquals(!flagB, hasBoxMethod(result, "readVal"))
      }

      optimizeWithProps(sources: _*)("flagA" -> false, "flagB" -> flagB) {
        (_, result) =>
          assertTrue(result.isSuccessful)
          assertTrue(
            "live Box.matches must remain after optimize",
            hasBoxMethod(result, "matches")
          )
          assertTrue(
            "live linktime branch helper must remain after optimize",
            hasBoxMethod(result, if (flagB) "flagBBranch" else "readVal")
          )
          assertFalse(
            "dead linktime branch must remain pruned after optimize",
            hasBoxMethod(result, if (flagB) "readVal" else "flagBBranch")
          )
          assertFalse(
            "no LinktimeIf may remain in Box after optimize",
            result.defns.exists {
              case d: nir.Defn.Define if d.name.top == boxCls =>
                d.insts.exists(_.isInstanceOf[nir.Inst.LinktimeIf])
              case _ => false
            }
          )
      }
    }
  }

  // Under Scala 3 closure lifting, non-capturing 0-arg SAM lambdas emit a
  // static 0-arg NIR Define (ty.args.isEmpty) carrying isLinktimeResolved.
  @Test def zeroArgRuntimeLambdaWithLinktimeBranchSurvivesOptimize(): Unit = {
    val sources = Seq(
      "props.scala" ->
        """|package scala.scalanative
           |
           |object props {
           |  @scalanative.unsafe.resolvedAtLinktime("flagA")
           |  def flagA: Boolean = scala.scalanative.unsafe.resolved
           |}
           |""".stripMargin,
      "main.scala" ->
        """|import java.util.function.BooleanSupplier
           |import scala.scalanative.props
           |
           |object Main {
           |  @noinline def eval(s: BooleanSupplier): Boolean = s.getAsBoolean()
           |  def main(args: Array[String]): Unit = {
           |    val s: BooleanSupplier = () =>
           |      if (props.flagA) ("a": AnyRef) eq ("b": AnyRef)
           |      else false
           |    println(eval(s))
           |  }
           |}
           |""".stripMargin
    )

    def hasStringRefComp(result: ReachabilityAnalysis.Result): Boolean =
      result.defns.exists {
        case d: nir.Defn.Define if d.name.top.id.startsWith("Main") =>
          d.insts.exists {
            case nir.Inst.Let(
                  _,
                  nir.Op.Comp(
                    _,
                    _,
                    nir.Val.String("a"),
                    nir.Val.String("b")
                  ),
                  _
                ) =>
              true
            case _ => false
          }
        case _ => false
      }

    for (flagA <- Seq(false, true)) {
      linkWithProps(sources: _*)("flagA" -> flagA) { (_, result) =>
        assertTrue(result.isSuccessful)
        assertFalse(
          "Main definitions must clear isLinktimeResolved after partial evaluation",
          result.defns.exists {
            case d: nir.Defn.Define if d.name.top.id.startsWith("Main") =>
              d.attrs.isLinktimeResolved
            case _ => false
          }
        )
        assertEquals(flagA, hasStringRefComp(result))
        assertFalse(
          "no LinktimeIf may remain after link",
          result.defns.exists {
            case d: nir.Defn.Define =>
              d.insts.exists(_.isInstanceOf[nir.Inst.LinktimeIf])
            case _ => false
          }
        )
      }

      optimizeWithProps(sources: _*)("flagA" -> flagA) { (_, result) =>
        assertTrue(result.isSuccessful)
        // The comparison is kept as is, it is there only for the taken branch
        assertEquals(flagA, hasStringRefComp(result))
        assertFalse(
          "no LinktimeIf may remain after optimize",
          result.defns.exists {
            case d: nir.Defn.Define =>
              d.insts.exists(_.isInstanceOf[nir.Inst.LinktimeIf])
            case _ => false
          }
        )
      }
    }
  }

  @Test def calculatedLinktimeMethodResolvingPropertyInBranch(): Unit = {
    implicit val pos: nir.SourcePosition = nir.SourcePosition.NoPosition
    implicit val scopeId: nir.ScopeId = nir.ScopeId.TopLevel

    linkWithProps(
      "main.scala" ->
        """|object Main {
           |  def main(args: Array[String]): Unit = ()
           |}
           |""".stripMargin
    )() { (baseConfig, baseResult) =>
      val mainModule = nir.Global.Top("Main$")
      val calcName = mainModule.member(
        nir.Sig.Method("calcExt", Seq(nir.Rt.String))
      )
      val checkName = mainModule.member(
        nir.Sig.Method("checkCalc", Seq(nir.Type.Bool))
      )

      val calcDefn = {
        val fresh = nir.Fresh()
        val lEntry = fresh()
        val lThen = fresh()
        val lElse = fresh()
        val lMerge = fresh()
        val propLocal = fresh()
        val deadPropLocal = fresh()
        val mergeParam = nir.Val.Local(fresh(), nir.Rt.String)
        nir.Defn.Define(
          attrs = nir.Attrs.None
            .withInlineHint(nir.Attr.AlwaysInline)
            .withIsLinktimeResolved(true),
          name = calcName,
          ty = nir.Type.Function(Seq.empty, nir.Rt.String),
          insts = Seq(
            nir.Inst.Label(lEntry, Seq.empty),
            nir.Inst.LinktimeIf(
              nir.LinktimeCondition.SimpleCondition(
                "useCustom",
                nir.Comp.Ieq,
                nir.Val.True
              ),
              nir.Next.Label(lThen, Seq.empty),
              nir.Next.Label(lElse, Seq.empty)
            ),
            nir.Inst.Label(lThen, Seq.empty),
            nir.Inst.Let(
              propLocal,
              nir.Op.Call(
                nir.Linktime.PropertyResolveFunctionTy(nir.Rt.String),
                nir.Linktime.PropertyResolveFunction(nir.Rt.String),
                Seq(nir.Val.String("custom.ext"))
              ),
              nir.Next.None
            ),
            nir.Inst.Jump(
              nir.Next.Label(
                lMerge,
                Seq(nir.Val.Local(propLocal, nir.Rt.String))
              )
            ),
            nir.Inst.Label(lElse, Seq.empty),
            nir.Inst.Let(
              deadPropLocal,
              nir.Op.Call(
                nir.Linktime.PropertyResolveFunctionTy(nir.Rt.String),
                nir.Linktime.PropertyResolveFunction(nir.Rt.String),
                Seq(nir.Val.String("default.ext"))
              ),
              nir.Next.None
            ),
            nir.Inst.Jump(
              nir.Next.Label(
                lMerge,
                Seq(nir.Val.Local(deadPropLocal, nir.Rt.String))
              )
            ),
            nir.Inst.Label(lMerge, Seq(mergeParam)),
            nir.Inst.Ret(mergeParam)
          )
        )
      }

      val checkDefn = {
        val fresh = nir.Fresh()
        val lEntry = fresh()
        val lThen = fresh()
        val lElse = fresh()
        nir.Defn.Define(
          attrs = nir.Attrs.None
            .withInlineHint(nir.Attr.AlwaysInline)
            .withIsLinktimeResolved(true),
          name = checkName,
          ty = nir.Type.Function(Seq.empty, nir.Type.Bool),
          insts = Seq(
            nir.Inst.Label(lEntry, Seq.empty),
            nir.Inst.LinktimeIf(
              nir.LinktimeCondition.SimpleCondition(
                nir.Mangle(calcName),
                nir.Comp.Ieq,
                nir.Val.String(".custom")
              ),
              nir.Next.Label(lThen, Seq.empty),
              nir.Next.Label(lElse, Seq.empty)
            ),
            nir.Inst.Label(lThen, Seq.empty),
            nir.Inst.Ret(nir.Val.True),
            nir.Inst.Label(lElse, Seq.empty),
            nir.Inst.Ret(nir.Val.False)
          )
        )
      }

      val allDefns = baseResult.defns ++ Seq(calcDefn, checkDefn)

      for ((useCustom, props, expectedExt, expectedMatch) <- Seq(
            (
              true,
              Map[String, Any]("useCustom" -> true, "custom.ext" -> ".custom"),
              ".custom",
              nir.Val.True
            ),
            (
              false,
              Map[String, Any]("useCustom" -> false, "default.ext" -> ".so"),
              ".so",
              nir.Val.False
            )
          )) {
        val cfg = baseConfig.withCompilerConfig(_.withLinktimeProperties(props))
        val linked = Link(
          cfg,
          baseResult.entries ++ Seq(checkName, calcName),
          allDefns
        ) match {
          case res: ReachabilityAnalysis.Result => res
          case other                            =>
            fail(
              s"Expected in-memory link to succeed for useCustom=$useCustom, got $other"
            )
              .asInstanceOf[ReachabilityAnalysis.Result]
        }

        assertEquals(
          Some(nir.Val.String(expectedExt)),
          linked.resolvedVals.get(nir.Mangle(calcName))
        )
        assertEquals(
          Some(expectedMatch),
          linked.resolvedVals.get(nir.Mangle(checkName))
        )
        val foldedCalc = linked.defns.collectFirst {
          case d: nir.Defn.Define if d.name == calcName => d
        }
        assertEquals(
          Some(Seq(nir.Val.String(expectedExt))),
          foldedCalc.map(_.insts.collect { case nir.Inst.Ret(v) => v })
        )
      }
    }
  }

  @Test def partiallyEvaluatedRemovesDeadBlocksWithoutLinktimeIf(): Unit = {
    implicit val pos: nir.SourcePosition = nir.SourcePosition.NoPosition
    implicit val scopeId: nir.ScopeId = nir.ScopeId.TopLevel

    linkWithProps(
      "main.scala" ->
        """|object Main {
           |  def main(args: Array[String]): Unit = ()
           |}
           |""".stripMargin
    )() { (baseConfig, baseResult) =>
      val mainModule = nir.Global.Top("Main$")
      val helperName = mainModule.member(
        nir.Sig.Method("propWithDeadBlock", Seq(nir.Type.Int, nir.Type.Int))
      )
      val missingCallee = mainModule.member(
        nir.Sig.Method("neverLinkedMissing", Seq(nir.Type.Int))
      )

      val fresh = nir.Fresh()
      val lEntry = fresh()
      val lDead = fresh()
      val argParam = nir.Val.Local(fresh(), nir.Type.Int)
      val propLocal = fresh()
      val deadCallLocal = fresh()

      val helperDefn = nir.Defn.Define(
        attrs = nir.Attrs.None.withIsLinktimeResolved(true),
        name = helperName,
        ty = nir.Type.Function(Seq(nir.Type.Int), nir.Type.Int),
        insts = Seq(
          nir.Inst.Label(lEntry, Seq(argParam)),
          nir.Inst.Let(
            propLocal,
            nir.Op.Call(
              nir.Linktime.PropertyResolveFunctionTy(nir.Type.Int),
              nir.Linktime.PropertyResolveFunction(nir.Type.Int),
              Seq(nir.Val.String("prop.int"))
            ),
            nir.Next.None
          ),
          nir.Inst.Ret(nir.Val.Local(propLocal, nir.Type.Int)),
          nir.Inst.Label(lDead, Seq.empty),
          nir.Inst.Let(
            deadCallLocal,
            nir.Op.Call(
              nir.Type.Function(Seq.empty, nir.Type.Int),
              nir.Val.Global(missingCallee, nir.Type.Ptr),
              Seq.empty
            ),
            nir.Next.None
          ),
          nir.Inst.Ret(nir.Val.Local(deadCallLocal, nir.Type.Int))
        )
      )

      val cfg = baseConfig.withCompilerConfig(
        _.withLinktimeProperties(Map("prop.int" -> 77))
      )
      val linked = Link(
        cfg,
        baseResult.entries :+ helperName,
        baseResult.defns :+ helperDefn
      ) match {
        case res: ReachabilityAnalysis.Result => res
        case other                            =>
          fail(s"Dead block in partiallyEvaluated should be pruned, got $other")
            .asInstanceOf[ReachabilityAnalysis.Result]
      }

      val resolvedHelper = linked.defns
        .collectFirst {
          case d: nir.Defn.Define if d.name == helperName => d
        }
        .getOrElse(
          fail("Missing resolved helper").asInstanceOf[nir.Defn.Define]
        )
      assertFalse(resolvedHelper.attrs.isLinktimeResolved)
      assertFalse(
        "dead label must be removed by partiallyEvaluated",
        resolvedHelper.insts.exists {
          case nir.Inst.Label(id, _) => id == lDead
          case _                     => false
        }
      )
    }
  }

  @Test def partiallyEvaluatedResolvesPropertiesOnlyInLiveBlocks(): Unit = {
    implicit val pos: nir.SourcePosition = nir.SourcePosition.NoPosition
    implicit val scopeId: nir.ScopeId = nir.ScopeId.TopLevel

    linkWithProps(
      "main.scala" ->
        """|object Main {
           |  def main(args: Array[String]): Unit = ()
           |}
           |""".stripMargin
    )() { (baseConfig, baseResult) =>
      val mainModule = nir.Global.Top("Main$")
      val helperName = mainModule.member(
        nir.Sig.Method("propInLinktimeBranch", Seq(nir.Type.Int, nir.Type.Int))
      )
      val branchProp = "branch.prop"

      val fresh = nir.Fresh()
      val lEntry = fresh()
      val lThen = fresh()
      val lElse = fresh()
      val argParam = nir.Val.Local(fresh(), nir.Type.Int)
      val propLocal = fresh()

      // Takes an argument, so it is partially evaluated instead of interpreted
      val helperDefn = nir.Defn.Define(
        attrs = nir.Attrs.None.withIsLinktimeResolved(true),
        name = helperName,
        ty = nir.Type.Function(Seq(nir.Type.Int), nir.Type.Int),
        insts = Seq(
          nir.Inst.Label(lEntry, Seq(argParam)),
          nir.Inst.LinktimeIf(
            nir.LinktimeCondition.SimpleCondition(
              "useProp",
              nir.Comp.Ieq,
              nir.Val.True
            ),
            nir.Next.Label(lThen, Seq.empty),
            nir.Next.Label(lElse, Seq.empty)
          ),
          nir.Inst.Label(lThen, Seq.empty),
          nir.Inst.Let(
            propLocal,
            nir.Op.Call(
              nir.Linktime.PropertyResolveFunctionTy(nir.Type.Int),
              nir.Linktime.PropertyResolveFunction(nir.Type.Int),
              Seq(nir.Val.String(branchProp))
            ),
            nir.Next.None
          ),
          nir.Inst.Ret(nir.Val.Local(propLocal, nir.Type.Int)),
          nir.Inst.Label(lElse, Seq.empty),
          nir.Inst.Ret(argParam)
        )
      )

      def linkHelper(props: (String, Any)*): ReachabilityAnalysis.Result = {
        val cfg = baseConfig.withCompilerConfig(
          _.withLinktimeProperties(props.toMap)
        )
        Link(
          cfg,
          baseResult.entries :+ helperName,
          baseResult.defns :+ helperDefn
        ) match {
          case res: ReachabilityAnalysis.Result => res
          case other                            =>
            fail(s"Expected in-memory link to succeed for $props, got $other")
              .asInstanceOf[ReachabilityAnalysis.Result]
        }
      }
      def helperOps(result: ReachabilityAnalysis.Result): Seq[nir.Op] =
        result.defns
          .collectFirst {
            case d: nir.Defn.Define if d.name == helperName => d
          }
          .getOrElse(
            fail("Missing resolved helper").asInstanceOf[nir.Defn.Define]
          )
          .insts
          .collect { case nir.Inst.Let(_, op, _) => op }

      // The read sits in the branch removed at linktime, its property is unused
      val unused = linkHelper("useProp" -> false)
      assertEquals(Seq.empty, helperOps(unused))
      assertFalse(
        "property read only in a dead block must not be resolved",
        unused.resolvedVals.contains(branchProp)
      )

      val used = linkHelper("useProp" -> true, branchProp -> 77)
      assertEquals(Seq(nir.Op.Copy(nir.Val.Int(77))), helperOps(used))
      assertEquals(Some(nir.Val.Int(77)), used.resolvedVals.get(branchProp))

      // A read that stays reachable still needs its property
      val ex = assertThrows(
        classOf[LinkingException],
        () => linkHelper("useProp" -> true)
      )
      assertTrue(ex.getMessage, ex.getMessage.contains(s"`$branchProp`"))
    }
  }

  @Test def nestedLinktimeConditionsResolvedOnlyInLiveBlocks(): Unit = {
    val sources = Seq(
      "props.scala" ->
        """|package scala.scalanative
           |
           |object props {
           |  @scalanative.unsafe.resolvedAtLinktime("outer")
           |  def outer: Boolean = scala.scalanative.unsafe.resolved
           |
           |  @scalanative.unsafe.resolvedAtLinktime("inner")
           |  def inner: Boolean = scala.scalanative.unsafe.resolved
           |}
           |""".stripMargin,
      "main.scala" ->
        """|import scala.scalanative.props
           |
           |object Main {
           |  @noinline def select(x: Int): Int =
           |    if (props.outer) {
           |      if (props.inner) 11 else 22
           |    } else x
           |
           |  def main(args: Array[String]): Unit = println(select(args.length))
           |}
           |""".stripMargin
    )

    def selected(result: ReachabilityAnalysis.Result): Set[Int] = {
      val selectDefns = result.defns.collect {
        case d: nir.Defn.Define if (d.name match {
              case nir.Global.Member(nir.Global.Top("Main$"), sig) =>
                sig.unmangled match {
                  case nir.Sig.Method("select", _, _) => true
                  case _                              => false
                }
              case _ => false
            }) =>
          d
      }
      // An empty result must come from the linked method, not from its absence
      assertEquals("Main.select must be linked", 1, selectDefns.size)
      selectDefns.flatMap { d =>
        assertFalse(d.insts.exists(_.isInstanceOf[nir.Inst.LinktimeIf]))
        d.insts.flatMap {
          case nir.Inst.Ret(nir.Val.Int(v))                          => Seq(v)
          case nir.Inst.Jump(nir.Next.Label(_, Seq(nir.Val.Int(v)))) =>
            Seq(v)
          case _ => Nil
        }
      }.toSet
    }

    // The nested condition is in the removed branch, so `inner` is not needed
    linkWithProps(sources: _*)("outer" -> false) { (_, result) =>
      assertEquals(Set.empty[Int], selected(result))
      assertFalse(result.resolvedVals.contains("inner"))
    }
    for ((inner, expected) <- Seq(true -> 11, false -> 22))
      linkWithProps(sources: _*)("outer" -> true, "inner" -> inner) {
        (_, result) => assertEquals(Set(expected), selected(result))
      }

    // A nested condition that stays reachable still needs its property
    val ex = assertThrows(
      classOf[LinkingException],
      () => linkWithProps(sources: _*)("outer" -> true) { (_, _) => () }
    )
    assertTrue(ex.getMessage, ex.getMessage.contains("`inner`"))
  }

  private def shouldContainAll[T](
      expected: Iterable[T],
      actual: Iterable[T]
  ) = {
    val left = actual.toSet
    val right = expected.toSet
    assertTrue(s"underapproximation: ${left -- right}", (left -- right).isEmpty)
    assertTrue(s"overapproximation: ${right -- left}", (right -- left).isEmpty)
  }

  private def link[T](
      sources: Map[String, String]
  )(fn: (Method, ReachabilityAnalysis.Result) => T): T = {
    link(entry, sources) { (_, result) =>
      implicit val linkerResult: ReachabilityAnalysis.Result = result
      val MethodRef(_, mainMethod) =
        nir.Global.Top(entry).member(nir.Rt.ScalaMainSig): @unchecked
      fn(mainMethod, result)
    }
  }

  private def pathForNumber(n: Int) = {
    nir.Global.Member(
      owner = nir.Global.Top(module),
      sig = nir.Sig.Method(s"path$n", Seq(nir.Type.Unit))
    )
  }

  private def pathStrings(range: Range) = {
    range
      .map { n =>
        s"""|
            |@scalanative.annotation.stub
            |def path$n(): Unit = ???
            |""".stripMargin
      }
      .mkString("\n")
  }

  private def mayLinkWithProps(
      sources: (String, String)*
  )(
      props: (String, Any)*
  )(body: (Config, ReachabilityAnalysis) => Unit): Unit = {
    def setupConfig(config: NativeConfig): NativeConfig = {
      config
        .withLinktimeProperties(props.toMap)
        .withTargetTriple("x86_64-unknown-linux-gnu")
        .withLinkStubs(false)
    }
    mayLink(entry, sources.toMap, setupConfig = setupConfig)(body)
  }
  private def linkWithProps(
      sources: (String, String)*
  )(
      props: (String, Any)*
  )(body: (Config, ReachabilityAnalysis.Result) => Unit): Unit = {
    mayLinkWithProps(sources: _*)(props: _*) {
      case (config, analysis: ReachabilityAnalysis.Result) =>
        body(config, analysis)
      case _ => fail("Failed to link"); scala.scalanative.util.unreachable
    }
  }

  private def doesNotLinkWithProps(
      sources: (String, String)*
  )(props: (String, Any)*)(
      body: (Config, ReachabilityAnalysis.Failure) => Unit
  ): Unit = {
    mayLinkWithProps(sources: _*)(props: _*) {
      case (config, analysis: ReachabilityAnalysis.Failure) =>
        body(config, analysis)
      case _ =>
        fail("Expected code to not link"); scala.scalanative.util.unreachable
    }
  }

  private def optimizeWithProps(
      sources: (String, String)*
  )(
      props: (String, Any)*
  )(body: (Config, ReachabilityAnalysis.Result) => Unit): Unit = {
    def setupConfig(config: NativeConfig): NativeConfig = {
      config
        .withLinktimeProperties(props.toMap)
        .withTargetTriple("x86_64-unknown-linux-gnu")
        .withLinkStubs(false)
        .withOptimize(true)
        .withMode(scalanative.build.Mode.releaseFull)
    }
    optimize(entry, sources.toMap, setupConfig = setupConfig)(body)
  }

}
