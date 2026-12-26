package scala.scalanative
package codegen

import scala.collection.mutable

import scala.scalanative.build.Logger
import scala.scalanative.linker.{
  Class, Field, ReachabilityAnalysis, ScopeInfo, Unavailable
}

// scalafmt: { maxColumn = 120}
private[codegen] object Generate {
  private implicit val pos: nir.SourcePosition = nir.SourcePosition.NoPosition
  private implicit val scopeId: nir.ScopeId = nir.ScopeId.TopLevel
  import Impl._
  import ExternalThreadEntry._

  def apply(entry: Option[nir.Global.Top], defns: Seq[nir.Defn])(implicit
      meta: Metadata
  ): Seq[nir.Defn] =
    (new Impl(entry, defns)).generate()

  implicit def reachabilityAnalysis(implicit meta: Metadata): ReachabilityAnalysis.Result = meta.analysis

  private class Impl(entry: Option[nir.Global.Top], defns: Seq[nir.Defn])(implicit
      meta: Metadata
  ) {
    val buf = mutable.UnrolledBuffer.empty[nir.Defn]

    def generate(): Seq[nir.Defn] = {
      genDefnsExcludingGenerated()
      genInjects()
      entry.fold(genLibraryInit())(genMain(_))
      genTypeMetadata()
      genModuleAccessors()
      genBoxCaches()
      genLambdaInstances()

      buf.toSeq
    }

    def genDefnsExcludingGenerated(): Unit = {
      buf ++= defns
    }

    def genInjects(): Unit = {
      buf += InitDecl
      buf += RegisterStaticRootsDecl
      buf += RegisterReflectiveProxiesDecl
      buf += meta.reflectiveProxies
      buf ++= ThreadBootstrapDecls
      buf ++= Lower.injects
      if (meta.inlinesAllocation) buf ++= AllocationFastPath.injects
    }

    // RTTI of every class and trait, with its entries in the class list and in
    // the list of array classes
    def genTypeMetadata(): Unit = {
      buf += ITable.emptyDefn
      var totalRttiSize = 0L
      (meta.classes ++ meta.traits).foreach { info =>
        val rtti = meta.rtti(info)
        totalRttiSize += rtti.size
        val pos = info.position
        if (meta.classBase.offsetOf(rtti.name).isDefined)
          // The class base holds the value. This name becomes an alias, see
          // AbstractCodeGen.genGlobalDefn
          buf += nir.Defn.Var(nir.Attrs.None, rtti.name, rtti.struct, nir.Val.Zero(rtti.struct))(
            nir.SourcePosition.NoPosition
          )
        else
          buf += meta.globalSections.define(
            GlobalSections.ClassInfo,
            nir.Defn.Var(nir.Attrs.None, rtti.name, rtti.struct, rtti.value)(pos)
          )
        // Array markers are invisible to Class.forName
        if (!nir.Type.isArrayMarker(info.name))
          buf += classListEntry(rtti)(pos)
        if (nir.Type.isReferenceArrayClass(info.name))
          buf += arrayClassEntry(rtti)(pos)
      }
      if (meta.usesCompactClassRefs) {
        buf += meta.classBase.defn
        ClassReference.checkRange(totalRttiSize)
      }
    }

    // Lists the RTTI in the class list section iterated by Class.forName
    private def classListEntry(rtti: RuntimeTypeInformation)(implicit pos: nir.SourcePosition): nir.Defn.Var =
      meta.globalSections.define(
        GlobalSections.ClassList,
        nir.Defn.Var(
          nir.Attrs.None,
          rtti.name.owner.member(nir.Sig.Generated("classlist")),
          nir.Type.Ptr,
          rtti.const
        )
      )

    // Lists the RTTI and its size in the section read by runtime.ArrayClasses
    private def arrayClassEntry(rtti: RuntimeTypeInformation)(implicit pos: nir.SourcePosition): nir.Defn.Var =
      meta.globalSections.define(
        GlobalSections.ArrayClasses,
        nir.Defn.Var(
          nir.Attrs.None,
          rtti.name.owner.member(nir.Sig.Generated("arrayclass")),
          nir.Type.StructValue(Seq(nir.Type.Ptr, nir.Type.Size)),
          nir.Val.StructValue(Seq(rtti.const, nir.Val.Size(rtti.size)))
        )
      )

    /* Generate set of instructions using common exception handling, generate method
     * would return 0 if would execute successfully exception and 1 in otherwise */
    private def withExceptionHandler(isMain: Boolean)(
        body: (() => nir.Next.Unwind) => Seq[nir.Inst]
    )(implicit fresh: nir.Fresh): Seq[nir.Inst] = {
      val exc = nir.Val.Local(fresh(), nir.Rt.Throwable)
      val handler, thread, ueh, uehHandler = fresh()

      def unwind(): nir.Next.Unwind = {
        val exc = nir.Val.Local(fresh(), nir.Rt.Throwable)
        nir.Next.Unwind(exc, nir.Next.Label(handler, Seq(exc)))
      }
      body(unwind) ++ Seq(
        nir.Inst.Ret(nir.Val.Int(0)),
        nir.Inst.Label(handler, Seq(exc)),
        nir.Inst.Let(
          thread,
          nir.Op.Call(JavaThreadCurrentThreadSig, nir.Val.Global(JavaThreadCurrentThread, nir.Type.Ptr), Seq()),
          nir.Next.None
        ),
        nir.Inst.Let(
          ueh,
          nir.Op.Call(
            JavaThreadGetUEHSig,
            nir.Val.Global(JavaThreadGetUEH, nir.Type.Ptr),
            Seq(nir.Val.Local(thread, JavaThreadRef))
          ),
          nir.Next.None
        ),
        nir.Inst.Let(
          fresh(),
          nir.Op.Call(
            RuntimeExecuteUEHSig,
            nir.Val.Global(RuntimeExecuteUEH, nir.Type.Ptr),
            Seq(nir.Val.Null, nir.Val.Local(ueh, JavaThreadUEHRef), nir.Val.Local(thread, JavaThreadRef), exc)
          ),
          nir.Next.None
        )
      ) ++ (if (isMain)
              Seq(
                nir.Inst.Let(nir.Op.Call(RuntimeOnMainExitSig, RuntimeOnMainExit, Seq(nir.Val.Null)), nir.Next.None)
              )
            else Nil) ++ Seq(
        nir.Inst.Let(nir.Op.Call(ThreadBootstrapFailedSig, ThreadBootstrapFailed, Seq.empty), nir.Next.None),
        nir.Inst.Ret(nir.Val.Int(1))
      )
    }

    /* Generate class initializers to handle class instantiated using reflection */
    private def genClassInitializersCalls(
        unwind: () => nir.Next
    )(implicit fresh: nir.Fresh): Seq[nir.Inst] = {
      defns.collect {
        case defn @ nir.Defn.Define(_, name: nir.Global.Member, _, _, _) if name.sig.isClinit =>
          nir.Inst.Let(
            nir.Op.Call(
              nir.Type.Function(Seq.empty, nir.Type.Unit),
              nir.Val.Global(name, nir.Type.Ref(name.owner)),
              Seq.empty
            ),
            unwind()
          )(implicitly, defn.pos, implicitly)
      }
    }

    private def genMemoryInit(unwindProvider: () => nir.Next)(implicit fresh: nir.Fresh) = {
      def unwind: nir.Next = unwindProvider()

      val gcInit = nir.Inst.Let(nir.Op.Call(InitSig, Init, Seq.empty), unwind)
      // Runtime-owned static storage must be rooted before Scala initializers
      // can inflate monitors or trigger a collection.
      val registerRoots = nir.Inst.Let(nir.Op.Call(InitSig, RegisterStaticRoots, Seq.empty), unwind)
      // Reflective calls look proxies up in the program's table
      val registerProxies = nir.Inst.Let(
        nir.Op.Call(
          RegisterReflectiveProxiesSig,
          RegisterReflectiveProxies,
          Seq(nir.Val.Global(ReflectiveProxyTable.name, nir.Type.Ptr))
        ),
        unwind
      )
      Seq(gcInit, registerRoots, registerProxies)
    }

    private def genThreadBootstrap(library: Boolean, complete: Boolean)(implicit fresh: nir.Fresh): Seq[nir.Inst] = {
      val status = nir.Val.Local(fresh(), nir.Type.Int)
      val success = nir.Val.Local(fresh(), nir.Type.Bool)
      val ready, rejected = fresh()
      val call =
        if (complete)
          nir.Op.Call(ThreadBootstrapCompleteSig, ThreadBootstrapComplete, Seq(nir.Val.Bool(library)))
        else
          nir.Op.Call(ThreadBootstrapBeginSig, ThreadBootstrapBegin, Seq(nir.Val.Bool(library)))
      Seq(
        nir.Inst.Let(status.id, call, nir.Next.None),
        nir.Inst.Let(success.id, nir.Op.Comp(nir.Comp.Ieq, nir.Type.Int, status, nir.Val.Int(0)), nir.Next.None),
        nir.Inst.If(success, nir.Next.Label(ready, Nil), nir.Next.Label(rejected, Nil)),
        nir.Inst.Label(rejected, Nil),
        nir.Inst.Ret(nir.Val.Int(1)),
        nir.Inst.Label(ready, Nil)
      )
    }

    /* Injects definition of library initializers that needs to be called, when using Scala Native as shared library.
     * Injects basic handling of exceptions, prints stack trace and returns non-zero value on exception or 0 otherwise */
    def genLibraryInit(): Unit = {
      implicit val fresh: nir.Fresh = nir.Fresh()

      buf += nir.Defn.Define(
        nir.Attrs.None.withIsExtern(true),
        LibraryInitName,
        LibraryInitSig,
        withExceptionHandler(isMain = false) { unwindProvider =>
          val rt = nir.Val.Local(fresh(), Runtime)
          Seq(nir.Inst.Label(fresh(), Nil)) ++
            genThreadBootstrap(library = true, complete = false) ++
            genMemoryInit(unwindProvider) ++
            Seq(
              nir.Inst.Let(rt.id, nir.Op.Module(Runtime.name), unwindProvider()),
              nir.Inst.Let(nir.Op.Call(RuntimeInitLibrarySig, RuntimeInitLibrary, Seq(rt)), unwindProvider())
            ) ++
            genClassInitializersCalls(unwindProvider) ++
            genThreadBootstrap(library = true, complete = true)
        }
      )
    }

    def genMain(entry: nir.Global.Top): Unit = {
      validateMainEntry(entry)

      implicit val fresh = nir.Fresh()
      buf += nir.Defn.Define(
        nir.Attrs.None,
        MainName,
        MainSig,
        withExceptionHandler(isMain = true) { unwindProvider =>
          val entryMainTy = nir.Type.Function(Seq(ObjectArray), nir.Type.Unit)
          val entryMainMethod =
            nir.Val.Global(entry.member(nir.Rt.ScalaMainSig), nir.Type.Ptr)

          val argc = nir.Val.Local(fresh(), nir.Type.Int)
          val argv = nir.Val.Local(fresh(), nir.Type.Ptr)
          val rt = nir.Val.Local(fresh(), Runtime)
          val arr = nir.Val.Local(fresh(), ObjectArray)

          def unwind = unwindProvider()
          Seq(nir.Inst.Label(fresh(), Seq(argc, argv))) ++
            genThreadBootstrap(library = false, complete = false) ++
            genMemoryInit(unwindProvider) ++
            genClassInitializersCalls(unwindProvider) ++
            Seq(
              nir.Inst.Let(rt.id, nir.Op.Module(Runtime.name), unwind),
              nir.Inst.Let(
                arr.id,
                nir.Op.Call(RuntimeInitSig, RuntimeInit, Seq(rt, argc, argv)),
                unwind
              )
            ) ++ genThreadBootstrap(library = false, complete = true) ++ Seq(
              nir.Inst.Let(
                nir.Op.Call(entryMainTy, entryMainMethod, Seq(arr)),
                unwind
              ),
              nir.Inst.Let(nir.Op.Call(RuntimeOnShutdownSig, RuntimeOnShutdown, Seq(rt)), unwind)
            )
        }
      )
    }

    def genBoxCaches(): Unit =
      meta.boxCaches.foreach {
        case (cls, cache) =>
          val boxes = (0 until cache.size).map(i => Lower.cachedBox(cls, cache.min + i))
          val value = nir.Val.ArrayValue(boxes.head.ty, boxes)
          buf += genStaticInstance(cache.name, value.ty, value)(cls.position)
      }

    def genModuleAccessors(): Unit = {
      val LoadModuleSig = nir.Type.Function(
        Seq(nir.Type.Ptr, nir.Type.Ptr, nir.Type.Size, nir.Type.Ptr),
        nir.Type.Ptr
      )
      val LoadModuleDecl = nir.Defn.Declare(
        nir.Attrs.None.withIsExtern(true),
        Extern("__scalanative_loadModule"),
        LoadModuleSig
      )
      val LoadModule = nir.Val.Global(LoadModuleDecl.name, nir.Type.Ptr)
      val useSynchronizedAccessors = meta.platform.isMultithreadingEnabled
      if (useSynchronizedAccessors) {
        buf += LoadModuleDecl
      }

      meta.classes.foreach { cls =>
        if (cls.isModule && cls.allocated) {
          val name = cls.name
          val clsTy = cls.ty

          implicit val fresh = nir.Fresh()
          implicit val pos = cls.position

          val entry = fresh()
          val existing = fresh()
          val initialize = fresh()

          val slot = nir.Val.Local(fresh(), nir.Type.Ptr)
          val self = nir.Val.Local(fresh(), clsTy)
          val cond = nir.Val.Local(fresh(), nir.Type.Bool)
          val alloc = nir.Val.Local(fresh(), clsTy)

          if (cls.isConstantModule) {
            val instanceName = name.member(nir.Sig.Generated("instance"))
            buf += genStaticInstance(instanceName, meta.layouts.ObjectHeader.layout, staticHeader(cls))
          } else {
            val initSig = nir.Type.Function(Seq(clsTy), nir.Type.Unit)
            val init = nir.Val.Global(name.member(nir.Sig.Ctor(Seq.empty)), nir.Type.Ptr)

            val loadName = name.member(nir.Sig.Generated("load"))
            val loadSig = nir.Type.Function(Seq.empty, clsTy)

            // The module instance, null until initialized. Stored with other
            // global objects, which the GC scans as roots.
            val slotName = name.member(nir.Sig.Generated("slot"))
            buf += meta.globalSections.define(
              GlobalSections.GlobalObjects,
              nir.Defn.Var(nir.Attrs.None, slotName, nir.Type.Ptr, nir.Val.Null)
            )
            val selectSlot = nir.Op.Copy(nir.Val.Global(slotName, nir.Type.Ptr))

            /*  singlethreaded module load
             *  Uses simplified algorithm with lower overhead
             *  val instance = module$slot
             *  if (instance != null) instance
             *  else {
             *    val instance = alloc
             *    module$slot = instance
             *    moduleCtor(instance)
             *    instance
             *  }
             */
            def loadSinglethreadImpl: Seq[nir.Inst] = {
              Seq(
                nir.Inst.Label(entry, Seq.empty),
                nir.Inst.Let(slot.id, selectSlot, nir.Next.None),
                nir.Inst.Let(self.id, nir.Op.Load(clsTy, slot), nir.Next.None),
                nir.Inst.Let(
                  cond.id,
                  nir.Op.Comp(nir.Comp.Ine, nir.Rt.Object, self, nir.Val.Null),
                  nir.Next.None
                ),
                nir.Inst.If(cond, nir.Next(existing), nir.Next(initialize)),
                nir.Inst.Label(existing, Seq.empty),
                nir.Inst.Ret(self),
                nir.Inst.Label(initialize, Seq.empty),
                nir.Inst.Let(
                  alloc.id,
                  nir.Op.Classalloc(name, zone = None),
                  nir.Next.None
                ),
                nir.Inst.Let(nir.Op.Store(clsTy, slot, alloc), nir.Next.None),
                nir.Inst.Let(nir.Op.Call(initSig, init, Seq(alloc)), nir.Next.None),
                nir.Inst.Ret(alloc)
              )
            }

            /*  // Multithreading-safe module load
             *  val slot = &module$slot
             *  val instance = atomic_load(slot, acquire)
             *  if (instance != null && (instance & 1) == 0 && instance.rtti == rtti) instance
             *  else __scalanative_loadModule(slot, rtti, size, ctor)
             *
             *  Underlying C function implements the main logic of module initialization and synchronization.
             *  Its fast path (`__scalanative_loadModule` in module_load.c) is duplicated here: without LTO
             *  the C function is never inlined, so every module access would pay an out-of-line call.
             *  The tag bit rejects an in-progress InitializationContext, the rtti check rejects
             *  anything else that is not the initialized instance, exactly like the C fast path.
             *  For single-threaded usage we use the old implementation
             */
            def loadMultithreadingSafeImpl: Seq[nir.Inst] = {
              val size = meta.layout(cls).size
              val rtti = meta.rtti(cls).const

              val checkTag = fresh()
              val checkRtti = fresh()
              val slow = fresh()
              val notNull = nir.Val.Local(fresh(), nir.Type.Bool)
              val asLong = nir.Val.Local(fresh(), nir.Type.Long)
              val tagBit = nir.Val.Local(fresh(), nir.Type.Long)
              val untagged = nir.Val.Local(fresh(), nir.Type.Bool)
              val selfPtr = nir.Val.Local(fresh(), nir.Type.Ptr)
              val rttiOk = nir.Val.Local(fresh(), nir.Type.Bool)
              val loaded = nir.Val.Local(fresh(), clsTy)

              Seq(
                nir.Inst.Label(entry, Seq.empty),
                nir.Inst.Let(slot.id, selectSlot, nir.Next.None),
                nir.Inst.Let(
                  self.id,
                  nir.Op.Load(clsTy, slot, Some(nir.MemoryOrder.Acquire)),
                  nir.Next.None
                ),
                nir.Inst.Let(
                  notNull.id,
                  nir.Op.Comp(nir.Comp.Ine, nir.Rt.Object, self, nir.Val.Null),
                  nir.Next.None
                ),
                nir.Inst.If(notNull, nir.Next(checkTag), nir.Next(slow)),
                nir.Inst.Label(checkTag, Seq.empty),
                nir.Inst.Let(
                  asLong.id,
                  nir.Op.Conv(nir.Conv.Ptrtoint, nir.Type.Long, self),
                  nir.Next.None
                ),
                nir.Inst.Let(
                  tagBit.id,
                  nir.Op.Bin(nir.Bin.And, nir.Type.Long, asLong, nir.Val.Long(1L)),
                  nir.Next.None
                ),
                nir.Inst.Let(
                  untagged.id,
                  nir.Op.Comp(nir.Comp.Ieq, nir.Type.Long, tagBit, nir.Val.Long(0L)),
                  nir.Next.None
                ),
                nir.Inst.If(untagged, nir.Next(checkRtti), nir.Next(slow)),
                nir.Inst.Label(checkRtti, Seq.empty),
                nir.Inst.Let(
                  selfPtr.id,
                  nir.Op.Conv(nir.Conv.Bitcast, nir.Type.Ptr, self),
                  nir.Next.None
                ),
                nir.Inst.Let(
                  rttiOk.id,
                  nir.Op.Call(Lower.ObjectHasRttiSig, Lower.ObjectHasRtti, Seq(selfPtr, rtti)),
                  nir.Next.None
                ),
                nir.Inst.If(rttiOk, nir.Next(existing), nir.Next(slow)),
                nir.Inst.Label(existing, Seq.empty),
                nir.Inst.Ret(self),
                nir.Inst.Label(slow, Seq.empty),
                nir.Inst.Let(
                  loaded.id,
                  nir.Op.Call(
                    LoadModuleSig,
                    LoadModule,
                    Seq(slot, rtti, nir.Val.Size(size), init)
                  ),
                  nir.Next.None
                ),
                nir.Inst.Ret(loaded)
              )
            }

            // Generate definition of module load function such as "module$G4load"
            // The callers will be generated while lowering "Op.Module", see "codegen/Lower.scala".
            val loadDefn = nir.Defn.Define(
              nir.Attrs.None.withInlineHint(
                if (useSynchronizedAccessors) nir.Attr.MayInline
                else nir.Attr.NoInline
              ),
              loadName,
              loadSig,
              if (useSynchronizedAccessors) loadMultithreadingSafeImpl
              else loadSinglethreadImpl
            )

            buf += loadDefn
          }
        }
      }
    }

    private def staticHeader(cls: Class): nir.Val.StructValue =
      nir.Val.StructValue(meta.staticHeaderWord(cls) :: meta.lockWordVals)

    /** A var: const does not allow to modify the lock word */
    private def genStaticInstance(name: nir.Global.Member, ty: nir.Type, value: nir.Val)(implicit
        pos: nir.SourcePosition
    ): nir.Defn =
      meta.globalSections.define(
        GlobalSections.GlobalObjects,
        nir.Defn.Var(nir.Attrs.None, name, ty, value)(
          // Keep the instance in the compilation unit of the class base
          if (meta.usesCompactClassRefs) nir.SourcePosition.NoPosition else pos
        )
      )

    /** Static instances of non-capturing lambdas, see Lower.genLambdaOp */
    def genLambdaInstances(): Unit = {
      meta.constantLambdas.foreach {
        case (impl, desc, cls) =>
          val layout = meta.layout(cls)
          val fields = layout.entries.map { fld =>
            if (fld.name == desc.implField)
              nir.Val.Global(impl, nir.Type.Ptr)
            else nir.Val.Zero(fld.ty)
          }
          buf += genStaticInstance(
            nir.LambdaDescriptor.constantInstance(impl),
            layout.struct,
            nir.Val.StructValue(staticHeader(cls) +: fields)
          )(cls.position)
      }
    }

    private def validateMainEntry(entry: nir.Global.Top): Unit = {
      def fail(reason: String): Nothing =
        util.unsupported(s"Entry ${entry.id} $reason")

      val info = reachabilityAnalysis.infos.getOrElse(entry, fail("not linked"))
      info match {
        case cls: Class =>
          cls.resolve(nir.Rt.ScalaMainSig).getOrElse {
            fail(s"does not contain ${nir.Rt.ScalaMainSig}")
          }
        case _: Unavailable => fail("unavailable")
        case _              => util.unreachable
      }
    }
  }

  private object Impl {
    val rttiModule = nir.Global.Top("scala.scalanative.runtime.rtti$")

    val ObjectArray = nir.Type.Ref(nir.Global.Top("scala.scalanative.runtime.ObjectArray"))

    val Runtime = nir.Rt.Runtime
    val RuntimeInitSig = nir.Type.Function(Seq(Runtime, nir.Type.Int, nir.Type.Ptr), ObjectArray)
    val RuntimeInitName = Runtime.name.member(
      nir.Sig.Method("init", Seq(nir.Type.Int, nir.Type.Ptr, nir.Type.Array(nir.Rt.String)))
    )
    val RuntimeInit = nir.Val.Global(RuntimeInitName, nir.Type.Ptr)
    val RuntimeInitLibrarySig = nir.Type.Function(Seq(Runtime), nir.Type.Unit)
    val RuntimeInitLibraryName = Runtime.name.member(nir.Sig.Method("initLibrary", Seq(nir.Type.Unit)))
    val RuntimeInitLibrary = nir.Val.Global(RuntimeInitLibraryName, nir.Type.Ptr)
    val RuntimeOnShutdownSig = nir.Type.Function(Seq(Runtime), nir.Type.Unit)
    val RuntimeOnShutdownName = Runtime.name
      .member(nir.Sig.Method("onShutdown", Seq(nir.Type.Unit)))
    val RuntimeOnShutdown = nir.Val.Global(RuntimeOnShutdownName, nir.Type.Ptr)
    val RuntimeOnMainExitSig = nir.Type.Function(Seq(Runtime), nir.Type.Unit)
    val RuntimeOnMainExitName = Runtime.name
      .member(nir.Sig.Method("onMainExit", Seq(nir.Type.Unit)))
    val RuntimeOnMainExit = nir.Val.Global(RuntimeOnMainExitName, nir.Type.Ptr)

    val LibraryInitName = Extern("ScalaNativeInit")
    val LibraryInitSig = nir.Type.Function(Seq.empty, nir.Type.Int)

    val MainName = Extern("main")
    val MainSig = nir.Type.Function(Seq(nir.Type.Int, nir.Type.Ptr), nir.Type.Int)

    val JavaThread = nir.Global.Top("java.lang.Thread")
    val JavaThreadRef = nir.Type.Ref(JavaThread)

    val JavaThreadUEH = nir.Global.Top("java.lang.Thread$UncaughtExceptionHandler")
    val JavaThreadUEHRef = nir.Type.Ref(JavaThreadUEH)

    val JavaThreadCurrentThreadSig = nir.Type.Function(Seq(), JavaThreadRef)
    val JavaThreadCurrentThread = JavaThread.member(
      nir.Sig.Method("currentThread", Seq(JavaThreadRef), scope = nir.Sig.Scope.PublicStatic)
    )

    val JavaThreadGetUEHSig = nir.Type.Function(Seq(JavaThreadRef), JavaThreadUEHRef)
    val JavaThreadGetUEH = JavaThread.member(
      nir.Sig.Method("getUncaughtExceptionHandler", Seq(JavaThreadUEHRef))
    )

    val RuntimeExecuteUEHSig =
      nir.Type.Function(Seq(Runtime, JavaThreadUEHRef, JavaThreadRef, nir.Rt.Throwable), nir.Type.Unit)
    val RuntimeExecuteUEH = Runtime.name.member(
      nir.Sig.Method(
        "executeUncaughtExceptionHandler",
        Seq(JavaThreadUEHRef, JavaThreadRef, nir.Rt.Throwable, nir.Type.Unit)
      )
    )

    val InitSig = nir.Type.Function(Seq.empty, nir.Type.Unit)
    val InitDecl = nir.Defn.Declare(nir.Attrs.None, Extern("scalanative_GC_init"), InitSig)
    val Init = nir.Val.Global(InitDecl.name, nir.Type.Ptr)

    val RegisterStaticRootsDecl =
      nir.Defn.Declare(nir.Attrs.None, Extern("scalanative_register_static_roots"), InitSig)
    val RegisterStaticRoots = nir.Val.Global(RegisterStaticRootsDecl.name, nir.Type.Ptr)

    val RegisterReflectiveProxiesSig = nir.Type.Function(Seq(nir.Type.Ptr), nir.Type.Unit)
    val RegisterReflectiveProxiesDecl = nir.Defn.Declare(
      nir.Attrs.None,
      Extern("scalanative_register_reflective_proxies"),
      RegisterReflectiveProxiesSig
    )
    val RegisterReflectiveProxies = nir.Val.Global(RegisterReflectiveProxiesDecl.name, nir.Type.Ptr)

  }

  def depends(implicit platform: PlatformInfo): Seq[nir.Global] = {
    Seq(
      ObjectArray.name,
      Runtime.name,
      RuntimeInit.name,
      RuntimeInitLibrary.name,
      RuntimeOnShutdown.name,
      RuntimeOnMainExit.name,
      RuntimeExecuteUEH,
      JavaThread,
      JavaThreadCurrentThread,
      JavaThreadGetUEH,
      JavaThreadUEH,
      AdoptThreadName,
      ReleaseThreadName
    )
  }
}
