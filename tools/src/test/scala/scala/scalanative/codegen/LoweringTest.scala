package scala.scalanative.codegen

import java.nio.file.Files

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.buildinfo.ScalaNativeBuildInfo
import scala.scalanative.{build, nir}

class LoweringTest extends CodeGenSpec {

  @Test def unboxTypedPtrAtExternCall(): Unit = lowered(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|import scala.scalanative.unsafe._
           |@extern object Native {
           |  def usePtr(p: Ptr[Byte]): CInt = extern
           |}
           |object Main {
           |  @noinline def invoke(p: Ptr[Byte]): CInt = Native.usePtr(p)
           |  def main(args: Array[String]): Unit =
           |    println(invoke(if (args.isEmpty) null else stackalloc[Byte]()))
           |}""".stripMargin
    ),
    setupConfig = _.withOptimize(false)
  )(assertTypedPtrExternCall)

  @Test def unboxTypedPtrAtOptimizedExternCall(): Unit = lowered(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|import scala.scalanative.unsafe._
           |@extern object Native {
           |  def usePtr(p: Ptr[Byte]): Unit = extern
           |}
           |object Main {
           |  @volatile var current: Ptr[Byte] = null
           |  @noinline def invoke(): Unit = Native.usePtr(current)
           |  def main(args: Array[String]): Unit = {
           |    current = if (args.length == 0) null else stackalloc[Byte]()
           |    invoke()
           |  }
           |}""".stripMargin
    ),
    setupConfig = _.withMode(build.Mode.releaseFast).withOptimize(true)
  )(assertTypedPtrExternCall)

  private def assertTypedPtrExternCall(defns: Seq[nir.Defn]): Unit = {
    val main = nir.Global.Top("Main$")
    val extern = nir.Global.Top("Native$").member(nir.Sig.Extern("usePtr"))
    val calls = defns.collect {
      case d: nir.Defn.Define if d.name.owner == main =>
        d.insts.collect {
          case nir.Inst.Let(
                _,
                nir.Op.Call(_, nir.Val.Global(name, _), args),
                _
              ) =>
            name -> args
        }
    }.flatten
    assertTrue(
      "missing call to usePtr with a runtime pointer",
      calls.exists {
        case (`extern`, Seq(nir.Val.Local(_, nir.Type.Ptr))) => true
        case _                                               => false
      }
    )
    assertFalse(
      "typed argument calls Boxes.unboxToPtr",
      calls.exists(_._1 == Lower.UnboxTo(nir.Rt.BoxedPtr))
    )
  }

  @Test def unboxTypedValuesAtOptimizedExternCall(): Unit = lowered(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|import scala.runtime.BoxesRunTime
           |import scala.scalanative.unsafe._
           |@extern object Native {
           |  def consume(a: CArray[CInt, Nat._1], n: CSize, f: CFuncPtr0[CInt],
           |              i: CInt, d: CDouble, b: Boolean): Unit = extern
           |}
           |object Main {
           |  @volatile var array: CArray[CInt, Nat._1] = null
           |  @volatile var size: CSize = null
           |  @volatile var func: CFuncPtr0[CInt] = null
           |  @volatile var integer: java.lang.Integer = null
           |  @volatile var double: java.lang.Double = null
           |  @volatile var bool: java.lang.Boolean = null
           |  @noinline def invoke(): Unit = Native.consume(array, size, func,
           |    BoxesRunTime.unboxToInt(integer), BoxesRunTime.unboxToDouble(double),
           |    BoxesRunTime.unboxToBoolean(bool))
           |  def main(args: Array[String]): Unit = invoke()
           |}""".stripMargin
    ),
    setupConfig = _.withMode(build.Mode.releaseFast).withOptimize(true)
  ) { defns =>
    val insts = mainMethod(defns, "invoke", Seq(nir.Type.Unit))
    val extern = nir.Global.Top("Native$").member(nir.Sig.Extern("consume"))
    val zeros = Seq(
      nir.Val.Null,
      nir.Val.Size(0),
      nir.Val.Null,
      nir.Val.Int(0),
      nir.Val.Double(0d),
      nir.Val.False
    )
    val args = insts
      .collectFirst {
        case nir.Inst.Let(
              _,
              nir.Op.Call(_, nir.Val.Global(`extern`, _), args),
              _
            ) =>
          args
      }
      .getOrElse(sys.error("missing call to consume"))
    assertEquals(
      zeros.map(value => if (value == nir.Val.Null) nir.Type.Ptr else value.ty),
      args.map(_.ty)
    )
    val nullEdges = insts.collect {
      case nir.Inst.If(_, nir.Next.Label(_, Seq(value)), _) if value.isZero =>
        value
    }
    assertEquals(zeros, nullEdges)
    assertFalse(insts.exists {
      case nir.Inst.Let(_, nir.Op.Call(_, nir.Val.Global(name, _), _), _) =>
        Lower.UnboxTo.valuesIterator.contains(name)
      case _ => false
    })
  }

  @Test def unboxErasedPtrThroughHelper(): Unit = lowered(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|import scala.scalanative.runtime.{Boxes, RawPtr}
           |import scala.scalanative.unsafe._
           |@extern object Native {
           |  def useRaw(p: RawPtr): CInt = extern
           |}
           |object Main {
           |  @volatile var current: AnyRef = null
           |  @noinline def invoke(p: AnyRef): CInt = Native.useRaw(Boxes.unboxToPtr(p))
           |  def main(args: Array[String]): Unit = {
           |    current = if (args.isEmpty) new Object else stackalloc[Byte]()
           |    println(invoke(current))
           |  }
           |}""".stripMargin
    ),
    setupConfig = _.withMode(build.Mode.releaseFast).withOptimize(true)
  ) { defns =>
    val insts = mainMethod(defns, "invoke", Seq(nir.Rt.Object, nir.Type.Int))
    assertTrue(
      "erased pointer must be checked by the unboxing helper",
      insts.exists(isCallTo(_, Lower.UnboxTo(nir.Rt.BoxedPtr)))
    )
  }

  @Test def unboxErasedJavaBoxesInline(): Unit = lowered(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|object Main {
           |  @noinline def invoke(a: Any, b: Any): Long = a.asInstanceOf[Int] + b.asInstanceOf[Long]
           |  def main(args: Array[String]): Unit = println(invoke(args.length, 1L))
           |}""".stripMargin
    ),
    setupConfig = _.withMode(build.Mode.releaseFast).withOptimize(true)
  ) { defns =>
    val insts = mainMethod(
      defns,
      "invoke",
      Seq(nir.Rt.Object, nir.Rt.Object, nir.Type.Long)
    )
    assertFalse(
      "erased Java boxes are unboxed inline",
      insts.exists(inst =>
        Lower.UnboxTo.valuesIterator.exists(isCallTo(inst, _))
      )
    )
    assertTrue(
      "a value of another class throws ClassCastException",
      insts.exists(isCallTo(_, Lower.throwClassCast))
    )
  }

  @Test def boxAllocatesInline(): Unit = lowered(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|object Main {
           |  @noinline def invoke(i: Int, d: Double, a: Array[Any]): Unit = { a(0) = i; a(1) = d }
           |  def main(args: Array[String]): Unit = {
           |    val a = new Array[Any](2)
           |    invoke(args.length, 1.0, a)
           |    println(a.toList)
           |  }
           |}""".stripMargin
    ),
    setupConfig = _.withMode(build.Mode.releaseFast).withOptimize(true)
  ) { defns =>
    val insts = mainMethod(
      defns,
      "invoke",
      Seq(
        nir.Type.Int,
        nir.Type.Double,
        nir.Type.Array(nir.Rt.Object),
        nir.Type.Unit
      )
    )
    val boxCalls =
      insts.count(inst => Lower.BoxTo.valuesIterator.exists(isCallTo(inst, _)))
    assertEquals("boxes are allocated inline", 0, boxCalls)
    assertEquals(
      "allocations",
      2,
      insts.count(isCallTo(_, Lower.allocSmallName))
    )
    val cache = Lower.BoxCaches(nir.Global.Top("java.lang.Integer")).name
    assertTrue(
      "small Integers come from the static cache",
      insts.exists {
        case nir.Inst
              .Let(_, nir.Op.Elem(_, nir.Val.Global(`cache`, _), _), _) =>
          true
        case _ => false
      }
    )
  }

  @Test def unboxTypedPtrPreservesLoopPoll(): Unit = lowered(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|import scala.scalanative.unsafe._
           |@extern object Native {
           |  def usePtr(p: Ptr[Byte], i: CInt): CInt = extern
           |}
           |object Main {
           |  @noinline def scan(p: Ptr[Byte], size: Int): Int = {
           |    var sum = 0
           |    var i = 0
           |    while (i < size) {
           |      sum += Native.usePtr(p, i)
           |      i += 1
           |    }
           |    sum
           |  }
           |  def main(args: Array[String]): Unit = {
           |    println(Native.usePtr(null, 0))
           |    println(scan(if (args.isEmpty) null else stackalloc[Byte](), args.length))
           |  }
           |}""".stripMargin
    ),
    setupConfig = _.withOptimize(false)
      .withGC(build.GC.immix)
      .withMultithreading(true)
      .withSemanticsConfig(
        _.withFinalFields(build.JVMMemoryModelCompliance.Strict)
      )
  ) { defns =>
    val extern = nir.Global.Top("Native$").member(nir.Sig.Extern("usePtr"))
    val main = mainMethod(
      defns,
      "main",
      Seq(nir.Type.Array(nir.Rt.String), nir.Type.Unit)
    )
    assertTrue(main.exists {
      case nir.Inst.Let(
            _,
            nir.Op.Call(
              _,
              nir.Val.Global(`extern`, _),
              Seq(nir.Val.Null, nir.Val.Int(0))
            ),
            _
          ) =>
        true
      case _ => false
    })

    val insts = mainMethod(
      defns,
      "scan",
      Seq(nir.Rt.BoxedPtr, nir.Type.Int, nir.Type.Int)
    )
    val call = insts.indexWhere(isCallTo(_, extern))
    assertTrue("missing call to usePtr", call >= 0)
    val labels = insts.zipWithIndex.collect {
      case (nir.Inst.Label(id, _), index) => id -> index
    }.toMap
    val backedge = insts.zipWithIndex.collectFirst {
      case (nir.Inst.Jump(nir.Next.Label(target, _)), index)
          if labels(target) < call && index > call =>
        index
    }
    assertTrue(
      "missing GC poll immediately before the loop backedge",
      backedge.exists(index => isCallTo(insts(index - 1), Lower.GCYieldName))
    )
    assertFalse(insts.exists(isCallTo(_, Lower.UnboxTo(nir.Rt.BoxedPtr))))
    val fence = insts.indexWhere {
      case nir.Inst.Let(_, nir.Op.Fence(nir.MemoryOrder.Acquire), _) => true
      case _                                                         => false
    }
    val load = insts.indexWhere {
      case nir.Inst.Let(_, nir.Op.Load(nir.Type.Ptr, _, _, _), _) => true
      case _                                                      => false
    }
    assertTrue(
      "missing acquire fence before pointer load",
      fence >= 0 && fence < load && load < call
    )
  }

  private def mainMethod(
      defns: Seq[nir.Defn],
      method: String,
      types: Seq[nir.Type]
  ): Seq[nir.Inst] = {
    val name = nir.Global.Top("Main$").member(nir.Sig.Method(method, types))
    defns
      .collectFirst {
        case defn: nir.Defn.Define if defn.name == name => defn.insts
      }
      .getOrElse(sys.error(s"missing method $name"))
  }

  private def isCallTo(inst: nir.Inst, target: nir.Global): Boolean =
    inst match {
      case nir.Inst.Let(_, nir.Op.Call(_, nir.Val.Global(name, _), _), _) =>
        name == target
      case _ => false
    }

  @Test def issue4010(): Unit = codegen(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|
           |object Main {
           |  def main(args: Array[String]): Unit = {
           |    val foo = 42
           |    println(Option.empty[Any].getOrElse(throw new RuntimeException(s"foo=$foo")))
           |  }
           |}""".stripMargin
    ),
    setupConfig = _.withOptimize(false)
  ) {
    case (config, result, _) =>
      assertFalse(config.compilerConfig.optimize)
      assertTrue(result.isSuccessful)
  }

  // With opaque pointers, `bitcast ptr %x to ptr` is a no-op and should not be
  // emitted by the code generator. Lower rewrites such redundant bitcasts as
  // copies which are elided at codegen time.
  @Test def noRedundantPtrBitcast(): Unit = codegen(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|
           |object Main {
           |  def main(args: Array[String]): Unit = {
           |    val s = Set(1, 2, 3) ++ Set(3, 4, 5)
           |    println(s.size)
           |  }
           |}""".stripMargin
    )
  ) {
    case (_, _, outfiles) =>
      val pattern = """bitcast ptr %\S+ to ptr\b""".r
      val offending =
        outfiles.iterator.flatMap { path =>
          val content = new String(Files.readAllBytes(path))
          pattern
            .findAllMatchIn(content)
            .map(m => s"${path.getFileName}: ${m.matched}")
        }.toList
      assertTrue(
        s"Found redundant `bitcast ptr %x to ptr` in generated IR:\n${offending.mkString("\n")}",
        offending.isEmpty
      )
  }

  // Blocker calls must pass the module receiver before `attempted`.
  @Test def blockerCallsPassModuleReceiver(): Unit = {
    // Virtual threads exist only in the Scala 3 javalib.
    assumeTrue(ScalaNativeBuildInfo.scalaVersion.startsWith("3"))
    blockerCallsPassModuleReceiverImpl()
  }

  private def blockerCallsPassModuleReceiverImpl(): Unit = lowered(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|import scala.scalanative.unsafe._
           |
           |@extern object Native {
           |  @blocking def usleep(usec: CInt): CInt = extern
           |}
           |
           |object Main {
           |  def main(args: Array[String]): Unit = {
           |    val vt = Thread.ofVirtual().start(() => Native.usleep(1))
           |    vt.join()
           |  }
           |}""".stripMargin
    ),
    // Virtual threads need a target with continuations.
    setupConfig =
      _.withMultithreading(true).withTargetTriple("x86_64-unknown-linux-gnu")
  ) { defns =>
    import scala.scalanative.nir
    def definedType(name: nir.Global) = defns.collectFirst {
      case defn: nir.Defn.Define if defn.name == name => defn.ty
    }
    assertEquals(
      Some(Lower.RuntimeBlockerBeginTy),
      definedType(Lower.RuntimeBlockerBeginName)
    )
    assertEquals(
      Some(Lower.RuntimeBlockerEndTy),
      definedType(Lower.RuntimeBlockerEndName)
    )

    val insts = defns.collect { case defn: nir.Defn.Define => defn.insts }
    def callsTo(name: nir.Global) = insts.flatten.collect {
      case nir.Inst.Let(
            id,
            nir.Op.Call(_, nir.Val.Global(`name`, _), args),
            _
          ) =>
        (id, args)
    }
    // The compiler-inserted calls; those written in the runtime pass the module
    def inserted(calls: Seq[(nir.Local, Seq[nir.Val])]) =
      calls.filter(_._2.headOption.contains(nir.Val.Null))
    val begins = inserted(callsTo(Lower.RuntimeBlockerBeginName))
    val ends = inserted(callsTo(Lower.RuntimeBlockerEndName))
    assertTrue("no Blocker.begin call generated", begins.nonEmpty)
    assertEquals(begins.size, ends.size)
    begins.foreach { case (_, args) => assertEquals(Seq(nir.Val.Null), args) }
    val beginIds = begins.map(_._1).toSet
    ends.foreach {
      case (_, Seq(nir.Val.Null, nir.Val.Local(attempted, nir.Type.Bool))) =>
        assertTrue(beginIds.contains(attempted))
      case (_, args) => fail(s"unexpected Blocker.end arguments: $args")
    }
  }

  // Issue #122
  @Test def safepointPollDoesNotBreakTailCalls(): Unit =
    for (gc <- Seq(build.GC.immix, build.GC.commix))
      lowered(
        entry = "Main",
        sources = Map(
          "Main.scala" ->
            """|object Main {
               |  @noinline def isEven(n: Int): Boolean = if (n == 0) true else isOdd(n - 1)
               |  @noinline def isOdd(n: Int): Boolean = if (n == 0) false else isEven(n - 1)
               |  def main(args: Array[String]): Unit = println(isEven(args.length))
               |}""".stripMargin
        ),
        setupConfig = _.withGC(gc).withMultithreading(true)
      ) { defns =>
        def isCallTo(inst: nir.Inst)(p: nir.Global.Member => Boolean) =
          inst match {
            case nir.Inst.Let(
                  _,
                  nir.Op.Call(_, nir.Val.Global(name: nir.Global.Member, _), _),
                  _
                ) =>
              p(name)
            case _ => false
          }
        def isPoll(inst: nir.Inst) = isCallTo(inst)(_ == Lower.GCYieldName)
        def isMethod(id: String)(name: nir.Global.Member) =
          name.owner == nir.Global.Top("Main$") && (name.sig.unmangled match {
            case nir.Sig.Method(`id`, _, _) => true
            case _                          => false
          })

        for ((caller, callee) <- Seq(
              "isEven" -> "isOdd",
              "isOdd" -> "isEven"
            )) {
          val insts = defns.collectFirst {
            case defn: nir.Defn.Define if isMethod(caller)(defn.name) =>
              defn.insts
          }.get
          val call = insts.indexWhere(isCallTo(_)(isMethod(callee)))
          assertTrue(s"$caller does not call $callee", call >= 0)
          val polls = insts.zipWithIndex.collect {
            case (inst, idx) if isPoll(inst) => idx
          }
          assertTrue(s"$caller does not poll for GC", polls.nonEmpty)
          assertTrue(
            s"$caller polls for GC after the call to $callee",
            polls.forall(_ < call)
          )
        }
      }

  // Issue #122
  @Test def mutualCallsStayInTailPosition(): Unit = codegen(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|object Main {
           |  @noinline def isEven(n: Int): Boolean = if (n == 0) true else isOdd(n - 1)
           |  @noinline def isOdd(n: Int): Boolean = if (n == 0) false else isEven(n - 1)
           |  def main(args: Array[String]): Unit = println(isEven(args.length))
           |}""".stripMargin
    ),
    setupConfig = _.withMultithreading(true)
  ) {
    case (config, _, outfiles) =>
      def defines(line: String, method: String) =
        line.startsWith("define") && line.contains(
          s"Main$$D${method.length}$method"
        )
      val source = outfiles
        .find { path =>
          new String(Files.readAllBytes(path))
            .split("\n")
            .exists(defines(_, "isEven"))
        }
        .getOrElse(throw new AssertionError("Missing definition of isEven"))
      val output = Files.createTempFile("tailcalls", ".ll")
      try {
        val command = Seq(
          config.clang.toAbsolutePath.toString,
          "-O2",
          "-S",
          "-emit-llvm",
          "-Wno-override-module",
          source.toAbsolutePath.toString,
          "-o",
          output.toAbsolutePath.toString
        )
        assertEquals(0, new ProcessBuilder(command: _*).start().waitFor())
        val optimized =
          new String(Files.readAllBytes(output)).split("\n").toIndexedSeq
        for ((caller, callee) <- Seq(
              "isEven" -> "isOdd",
              "isOdd" -> "isEven"
            )) {
          val body = optimized
            .dropWhile(!defines(_, caller))
            .takeWhile(_ != "}")
            .map(_.trim)
            .filter(!_.isEmpty)
          // Instructions executed from the given position until the function returns
          def untilReturn(from: Int): Seq[String] = body(from) match {
            case inst if inst.startsWith("ret ")       => Nil
            case inst if inst.startsWith("br label %") =>
              val label =
                inst.substring("br label %".length).split(",")(0) + ":"
              untilReturn(body.indexWhere(_.startsWith(label)) + 1)
            case inst => inst +: untilReturn(from + 1)
          }
          val call = body.indexWhere { inst =>
            inst.contains("call ") && inst.contains(
              s"Main$$D${callee.length}$callee"
            )
          }
          assertTrue(s"$caller does not call $callee", call >= 0)
          assertTrue(
            s"$caller does not tail call $callee: ${body(call)}",
            body(call).contains("tail call ")
          )
          val trailing = untilReturn(call + 1).filterNot(_.contains(" = phi "))
          assertTrue(
            s"$caller executes after calling $callee: ${trailing.mkString("; ")}",
            trailing.isEmpty
          )
        }
      } finally Files.deleteIfExists(output)
  }

  @Test def unistdCloseWrapsGcThreadStateTransition(): Unit = lowered(
    entry = "Main",
    sources = Map(
      "Main.scala" ->
        """|import scala.scalanative.posix.unistd
           |
           |object Main {
           |  @noinline def closeFd(fd: Int): Int = unistd.close(fd)
           |  @noinline def posixCloseFd(fd: Int): Int = unistd.posix_close(fd, 0)
           |  def main(args: Array[String]): Unit =
           |    println(closeFd(args.length) + posixCloseFd(args.length))
           |}""".stripMargin
    ),
    setupConfig =
      _.withMultithreading(true).withTargetTriple("x86_64-unknown-linux-gnu")
  ) { defns =>
    val unistd = nir.Global.Top("scala.scalanative.posix.unistd$")
    for ((method, symbol) <- Seq(
          "closeFd" -> "close",
          "posixCloseFd" -> "posix_close"
        )) {
      val extern = unistd.member(nir.Sig.Extern(symbol))
      val insts = mainMethod(defns, method, Seq(nir.Type.Int, nir.Type.Int))
      val sequence = insts.collect {
        case inst if isCallTo(inst, extern) => symbol
        case nir.Inst.Let(
              _,
              nir.Op.Call(_, Lower.GCSetMutatorThreadState, args),
              _
            ) =>
          args match {
            case Seq(nir.Val.Int(0)) => "managed"
            case Seq(nir.Val.Int(1)) => "unmanaged"
            case _                   => s"unknown state $args"
          }
      }
      assertEquals(
        s"GC thread state must be unmanaged only while calling $symbol",
        Seq("unmanaged", symbol, "managed"),
        sequence
      )
    }
  }

  @Test def polymorphicAtomicFieldUpdatersDoNotAllocatePtrBoxes(): Unit =
    lowered(
      "Main",
      Map(
        "Main.scala" ->
          """|import java.util.concurrent.atomic._
             |class Node {
             |  @volatile var head: AnyRef = null
             |  @volatile var tail: AnyRef = null
             |  @volatile var count: Int = 0
             |  @volatile var count2: Int = 0
             |  @volatile var stamp: Long = 0L
             |  @volatile var stamp2: Long = 0L
             |}
             |object Main {
             |  val headU = AtomicReferenceFieldUpdater.newUpdater(
             |    classOf[Node], classOf[AnyRef], "head"
             |  )
             |  val tailU = AtomicReferenceFieldUpdater.newUpdater(
             |    classOf[Node], classOf[AnyRef], "tail"
             |  )
             |  val countU = AtomicIntegerFieldUpdater.newUpdater(
             |    classOf[Node], "count"
             |  )
             |  val count2U = AtomicIntegerFieldUpdater.newUpdater(
             |    classOf[Node], "count2"
             |  )
             |  val stampU = AtomicLongFieldUpdater.newUpdater(
             |    classOf[Node], "stamp"
             |  )
             |  val stamp2U = AtomicLongFieldUpdater.newUpdater(
             |    classOf[Node], "stamp2"
             |  )
             |  @noinline def step(
             |      u: AtomicReferenceFieldUpdater[Node, AnyRef],
             |      iu: AtomicIntegerFieldUpdater[Node],
             |      lu: AtomicLongFieldUpdater[Node],
             |      n: Node,
             |      v: AnyRef
             |  ): Boolean = {
             |    val cur = u.getAndSet(n, v)
             |    val c = iu.getAndSet(n, 1) + iu.getAndIncrement(n) +
             |      iu.addAndGet(n, 2) + iu.getAndDecrement(n)
             |    val s = lu.getAndSet(n, c.toLong) + lu.incrementAndGet(n) +
             |      lu.decrementAndGet(n)
             |    u.compareAndSet(n, v, cur) || u.weakCompareAndSet(n, cur, v) || s < 0L
             |  }
             |  def main(args: Array[String]): Unit = {
             |    val n = new Node
             |    val u = if (args.length > 0) headU else tailU
             |    val iu = if (args.length > 0) countU else count2U
             |    val lu = if (args.length > 0) stampU else stamp2U
             |    step(u, iu, lu, n, args)
             |    iu.set(n, iu.get(n) + 1)
             |    lu.lazySet(n, lu.get(n) + 1L)
             |    println(s"${u.get(n)} ${iu.get(n)} ${lu.get(n)}")
             |  }
             |}""".stripMargin
      ),
      setupConfig = _.withMode(build.Mode.releaseFast)
    ) { defns =>
      val updaterImpls = defns.collect {
        case d: nir.Defn.Define
            if d.name.top.id.startsWith(
              "scala.scalanative.runtime.AtomicFieldUpdater$"
            ) && d.name.top.id.endsWith("Impl") =>
          d
      }
      val mainHotMethods = defns.collect {
        case d: nir.Defn.Define
            if d.name.top.id == "Main$" && (d.name.sig.unmangled match {
              case nir.Sig.Method(name, _, _) =>
                name == "step" || name.contains("lambda") ||
                  name.contains("anonfun")
              case _ => false
            }) =>
          d
      }
      assertTrue(
        "expected lowered AtomicFieldUpdater.*Impl methods",
        updaterImpls.nonEmpty
      )
      assertTrue(
        "expected lowered Main.step / FieldBinding methods",
        mainHotMethods.nonEmpty
      )
      val boxToPtr = Lower.BoxTo(nir.Rt.BoxedPtr)
      val boxedPtrRtti =
        nir.Rt.BoxedPtr.name.member(nir.Sig.Generated("type"))
      (updaterImpls ++ mainHotMethods).foreach { defn =>
        assertFalse(
          s"${defn.name.show} must not allocate or box Ptr on the hot path",
          defn.insts.exists {
            case inst if isCallTo(inst, boxToPtr)            => true
            case nir.Inst.Let(_, nir.Op.Call(_, _, args), _) =>
              args.exists {
                case nir.Val.Global(g, _) => g == boxedPtrRtti
                case _                    => false
              }
            case _ => false
          }
        )
      }
      val externCalls = updaterImpls.flatMap(_.insts.collect {
        case nir.Inst.Let(
              _,
              nir.Op.Call(_, nir.Val.Global(nir.Global.Member(_, sig), _), _),
              _
            ) if sig.isExtern =>
          sig.unmangled match {
            case nir.Sig.Extern(id) => id
            case _                  => ""
          }
      })
      assertTrue(
        s"expected direct atomic_exchange calls in updaterImpls, got: $externCalls",
        externCalls.exists(_.startsWith("scalanative_atomic_exchange_"))
      )
      assertTrue(
        s"expected direct atomic_fetch_add calls in updaterImpls, got: $externCalls",
        externCalls.exists(_.startsWith("scalanative_atomic_fetch_add_"))
      )
      assertTrue(
        s"expected direct atomic_fetch_sub calls in updaterImpls, got: $externCalls",
        externCalls.exists(_.startsWith("scalanative_atomic_fetch_sub_"))
      )
    }
}
