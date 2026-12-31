package scala.scalanative
package codegen

import scala.collection.mutable

import scalanative.linker.{Class, ReachabilityAnalysis, ScopeInfo, Trait}

private[scalanative] object Metadata {
  val InternedStrings = nir.Global.Top("java.lang.InternedStrings$")
}

private[scalanative] class Metadata(
    val analysis: ReachabilityAnalysis.Result,
    val buildConfig: build.Config,
    proxies: Seq[nir.Defn]
)(implicit val platform: PlatformInfo) {
  def config: build.NativeConfig = buildConfig.compilerConfig
  private implicit def self: Metadata = this

  /** See `build.Config.keepsFramePointers` */
  final val keepFramePointers: Boolean =
    buildConfig.keepsFramePointers

  /** Definitions carry `sanitize_address`, or ASan skips them */
  final val sanitizesAddress: Boolean =
    config.sanitizer.contains(build.Sanitizer.AddressSanitizer)

  /** ASan addresses the stack memory of a method through a pointer kept in its
   *  frame, which is stale once a multi-shot continuation relocates the frame:
   *  methods whose stack memory escapes are not instrumented.
   */
  final lazy val sanitizesRelocatedFrames: Boolean =
    sanitizesAddress && analysis.usesMultiShotContinuations

  /** See `build.TargetFunctionAttributes` */
  final val targetFunctionAttributes: Seq[(String, String)] =
    build.TargetFunctionAttributes(buildConfig)

  /** Some method is compiled for CPU features that others can't use */
  final val usesTargetFeatures: Boolean =
    analysis.defns.exists(_.attrs.targetFeatures.nonEmpty)

  /** Whole-program facts that code generation reads besides the definitions
   *  emitted to a file. Files generated with other facts are not reused, see
   *  IncrementalCodeGenContext.
   */
  def emissionFacts: Seq[Any] =
    Seq(
      keepFramePointers,
      sanitizesAddress,
      sanitizesRelocatedFrames,
      targetFunctionAttributes,
      // Read by an additional run of clang without LTO
      if (usesTargetFeatures) buildConfig.defaultTargetFeatures else None,
      usesTargetFeatures,
      usesCompactClassRefs,
      usesCompactHeaders,
      listsStringLiterals,
      inlinesAllocation
    )

  /** See AllocationFastPath */
  final lazy val inlinesAllocation: Boolean =
    AllocationFastPath.isUsed(config, analysis)

  /** String.intern is reachable: literals are listed in the StringList section
   */
  final val listsStringLiterals: Boolean =
    analysis.infos.contains(Metadata.InternedStrings)

  /** See ClassReference */
  final val usesCompactHeaders = ClassReference.usesCompactHeaders(config)

  /** Headers have a second word, the lock word */
  final val usesLockWords =
    platform.isMultithreadingEnabled && !usesCompactHeaders
  val lockWordType = if (usesLockWords) Some(nir.Type.Ptr) else None
  private[codegen] val lockWordVals = lockWordType.map(_ => nir.Val.Null).toList

  /** Aligns elements of arrays to 8 bytes, see ArrayHeader in objectHeader.h */
  private[codegen] val arrayHeaderPadding: List[nir.Val] =
    if (platform.is32Bit && !usesLockWords) nir.Val.Int(0) :: Nil
    else Nil

  /** See ClassReference */
  final val usesCompactClassRefs = ClassReference.isUsed(config)
  val headerWordType: nir.Type =
    if (usesCompactClassRefs) nir.Type.Long else nir.Type.Ptr

  val layouts = new CommonMemoryLayouts()
  val globalSections = new GlobalSections
  val rtti = mutable.Map.empty[linker.Info, RuntimeTypeInformation]
  val vtable = mutable.Map.empty[linker.Class, VirtualTable]
  val itable = mutable.Map.empty[linker.Class, ITable]
  val layout = mutable.Map.empty[linker.Class, FieldLayout]

  // Superclasses from the root, then the class itself, see lineage
  private val lineages = mutable.Map.empty[Class, Vector[Class]]
  val classes: Seq[Class] = initClasses()
  val traits: Seq[Trait] = analysis.infos.valuesIterator
    .collect {
      case info: Trait if isEmitted(info) => info
    }
    .toIndexedSeq
    .sortBy(_.name.mangle)
  private val traitKeys: Map[Trait, Int] =
    traits.map(trt => trt -> StableHash.traitKey(trt)).toMap

  checkDynsigKeys()
  initTraitMetadata()
  initClassMetadata()

  /** Allocated classes with statically allocated boxes, see Lower.BoxCaches */
  private[codegen] val boxCaches: Seq[(Class, Lower.BoxCache)] =
    Lower.BoxCaches.toSeq.sortBy(_._1.mangle).flatMap {
      case (name, cache) =>
        analysis.infos.get(name).collect {
          case cls: Class if cls.allocated => cls -> cache
        }
    }

  val classBase = new ClassBase

  /** The first header word of a statically allocated instance */
  private[codegen] def staticHeaderWord(cls: Class): nir.Val =
    if (usesCompactClassRefs) classBase.headerWord(cls)
    else rtti(cls).const

  // Traits some class does not store in the itable slot where their lookup
  // starts, with the largest number of slots between. Computed before
  // lowering, which reads it from several threads.
  private val displacedTraits: Map[Trait, Int] =
    itable.valuesIterator
      .flatMap(_.displaced)
      .toSeq
      .groupBy(_._1)
      .map { case (trt, all) => trt -> all.map(_._2).max }
  // Traits implemented by some class whose itable shifts the trait keys
  private val shiftedTraits: Set[Trait] =
    classes.iterator
      .filter(itable(_).shift != 0)
      .flatMap(itableTraits(_))
      .toSet

  lazy val linkedEnums: Seq[(nir.Global.Top, nir.Global.Member)] =
    linker.LinkedEnums.linked(analysis)

  /** Class instantiated by given nir.Op.Lambda */
  def lambdaClass(desc: nir.LambdaDescriptor, impl: nir.Global): Class =
    linker.LambdaClasses.classOf(analysis, desc, impl)

  // Descriptor of the static instance of each non-capturing implementation
  private lazy val constantLambdaDescriptors = {
    val instances =
      mutable.LinkedHashMap.empty[nir.Global.Member, nir.LambdaDescriptor]
    analysis.defns.foreach {
      case defn: nir.Defn.Define =>
        defn.insts.foreach {
          case nir.Inst.Let(
                _,
                nir.Op.Lambda(
                  desc,
                  nir.Val.Global(impl: nir.Global.Member, _),
                  Seq()
                ),
                _
              ) =>
            instances.getOrElseUpdate(impl, desc)
          case _ => ()
        }
      case _ => ()
    }
    instances
  }

  /** Non-capturing lambdas, each has a static instance */
  lazy val constantLambdas
      : Seq[(nir.Global.Member, nir.LambdaDescriptor, Class)] =
    constantLambdaDescriptors.iterator.map {
      case (impl, desc) => (impl, desc, lambdaClass(desc, impl))
    }.toSeq

  /** An implementation shared by descriptors has an instance for the first */
  def hasConstantInstance(
      impl: nir.Global.Member,
      desc: nir.LambdaDescriptor
  ): Boolean = {
    val instanceDesc = constantLambdaDescriptors.getOrElse(impl, null)
    instanceDesc != null && instanceDesc == desc
  }

  /** Lambda allocations (per method) that can be placed on the stack */
  lazy val stackAllocatedLambdas: Map[nir.Global, nir.LocalMap[Class]] =
    if (config.optimizerConfig.stackAllocateLambdas && config.mode != build.Mode.Debug && config.optimize)
      LambdaEscapeAnalysis(analysis)
    else Map.empty

  /** Proxies of reflectively called methods, registered at startup */
  lazy val reflectiveProxies: nir.Defn.Const =
    ReflectiveProxyTable.defn(proxies)

  /** Superclasses of the class from the root, then the class itself */
  def lineage(cls: Class): Vector[Class] = lineages(cls)

  /** Number of superclasses: 0 for java.lang.Object and primitives */
  def superclassCount(cls: Class): Int = lineage(cls).size - 1

  /** Whether `cls` is `ancestor` or one of its subclasses: `ancestor` has
   *  `depth` superclasses.
   */
  def isAt(cls: Class, depth: Int, ancestor: nir.Global.Top): Boolean =
    lineage(cls).lift(depth).exists(_.name == ancestor)

  /** WeakReference, SoftReference or PhantomReference for reference objects:
   *  java.lang.ref.Reference, a direct subclass of Object, is extended only by
   *  them.
   */
  def referenceKind(cls: Class): Option[nir.Global.Top] =
    if (!isAt(cls, 1, FieldLayout.Reference)) None
    else lineage(cls).lift(2).map(_.name)

  /** Every class of the program stores `trt` in the itable slot where its
   *  lookup starts, so a single probe decides any lookup. A whole-program fact
   *  used by generated code only: RTTI does not record it.
   */
  def alwaysAtHomeSlot(trt: Trait): Boolean = !displacedTraits.contains(trt)

  /** Largest number of slots, in any class of the program, between the slot
   *  where the lookup of `trt` starts and the one holding it. A whole-program
   *  fact used by generated code.
   */
  def maxDisplacement(trt: Trait): Int = displacedTraits.getOrElse(trt, 0)

  /** No class of the program shifts the key of `trt` in its itable, so lookups
   *  start at key & mask. A whole-program fact used by generated code.
   */
  def neverShifted(trt: Trait): Boolean = !shiftedTraits.contains(trt)

  /** Key of a trait in itables, see StableHash.traitKey */
  def traitKey(trt: Trait): Int = traitKeys(trt)

  /** Result of `Class.getInterfaces`: direct parents in declaration order. Like
   *  in the bytecode of scalac, without the ones inherited through another
   *  parent. Classes of the JDK are not compiled by scalac and keep them.
   */
  def interfaces(info: ScopeInfo): Seq[Trait] = info match {
    // Declared by runtime.Array, the superclass of all array classes
    case cls: Class if isAt(cls, 1, nir.Rt.GenericArray.name) =>
      lineage(cls)(1).traits
    case cls: Class => directInterfaces(cls, cls.traits, cls.parent)
    case trt: Trait => directInterfaces(trt, trt.traits, None)
  }

  private def directInterfaces(
      info: ScopeInfo,
      traits: Seq[Trait],
      superclass: Option[Class]
  ): Seq[Trait] = {
    val declared = traits.distinct.filterNot(isArrayMarker)
    if (isJavaClass(info)) declared
    else {
      val parents = declared ++ superclass
      declared.filterNot(trt => parents.exists(p => p != trt && p.is(trt)))
    }
  }

  /** Traits extended by `trt` that are not in `direct`, its `interfaces` */
  def inheritedInterfaces(trt: Trait, direct: Seq[Trait]): Seq[Trait] =
    implementedTraits(trt)(t => !isArrayMarker(t) && !direct.contains(t))

  private def isJavaClass(info: ScopeInfo): Boolean =
    info.name.id.startsWith("java.") || info.name.id.startsWith("javax.")

  /** Traits in the itable of the class: all implemented ones and the array
   *  markers used by type tests.
   */
  def itableTraits(cls: Class): Seq[Trait] =
    implementedTraits(cls)(traitKeys.contains)

  private def implementedTraits(
      info: ScopeInfo
  )(isIncluded: Trait => Boolean): Seq[Trait] =
    info.linearized
      .collect { case trt: Trait if trt != info && isIncluded(trt) => trt }
      .distinct
      .sortBy(_.name.mangle)

  private def isArrayMarker(trt: Trait): Boolean =
    nir.Type.isArrayMarker(trt.name)

  // A type test against T[] makes the class of T[] reachable
  private def isEmitted(trt: Trait): Boolean =
    !isArrayMarker(trt) ||
      analysis.infos.contains(nir.Type.arrayClassOfMarker(trt.name))

  // Classes in pre-order of the class hierarchy, primitive types first
  private def initClasses(): Seq[Class] = {
    val out = mutable.UnrolledBuffer.empty[Class]

    def loop(node: Class, parentLineage: Vector[Class]): Unit = {
      out += node
      val lineage = parentLineage :+ node
      lineages(node) = lineage
      node.subclasses
        .filter(_.parent.contains(node))
        .toSeq
        .sortBy(_.name.mangle)
        .foreach(loop(_, lineage))
    }

    nir.Rt.PrimitiveTypes.foreach { name =>
      loop(analysis.infos(name).asInstanceOf[Class], Vector.empty)
    }
    loop(analysis.infos(nir.Rt.Object.name).asInstanceOf[Class], Vector.empty)
    out.toSeq
  }

  /* Reflective calls look methods up by a hash of their signature, so two
   * signatures with the same key could dispatch to a wrong method.
   */
  private def checkDynsigKeys(): Unit = {
    val sigs = (analysis.dynsigs ++ proxies.map(_.name).collect {
      case name: nir.Global.Member => name.sig
    }).distinct
    sigs.groupBy(StableHash.dynsigKey).foreach {
      case (key, colliding) if colliding.size > 1 =>
        throw new build.BuildException(
          s"Reflective method signatures ${colliding.map(_.show).mkString(", ")} share the dispatch key $key"
        )
      case _ => ()
    }
  }

  def initClassMetadata(): Unit = {
    classes.foreach { node =>
      vtable(node) = new VirtualTable(node)
      layout(node) = new FieldLayout(node)
      itable(node) = ITable.build(node)
      rtti(node) = new RuntimeTypeInformation(node)
    }
  }

  def initTraitMetadata(): Unit = {
    traits.foreach { node =>
      rtti(node) = new RuntimeTypeInformation(node)
    }
  }
}
