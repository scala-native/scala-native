package scala.scalanative
package linker

import scala.collection.mutable

import scala.scalanative.linker.LinktimeIntrinsicCallsResolver.FoundServiceProviders

sealed abstract class Info {
  def attrs: nir.Attrs
  def name: nir.Global
  def position: nir.SourcePosition
}

sealed abstract class ScopeInfo extends Info {
  override def name: nir.Global.Top
  def ty: nir.Type.Ref = nir.Type.Ref(name)
  val members = mutable.UnrolledBuffer.empty[MemberInfo]
  val calls = mutable.Set.empty[nir.Sig]
  val responds = mutable.Map.empty[nir.Sig, nir.Global.Member]

  // Sorted: itable slots must not follow hash order. Read after reachability.
  lazy val methods: Seq[nir.Sig] =
    calls.toSeq.filter(_.isVirtual).sortBy(_.mangle)

  def isClass: Boolean = this.isInstanceOf[Class]
  def isTrait: Boolean = this.isInstanceOf[Trait]
  def is(info: ScopeInfo): Boolean
  def targets(sig: nir.Sig): mutable.Set[nir.Global.Member]
  def implementors: mutable.SortedSet[Class]

  lazy val linearized: Seq[ScopeInfo] = {
    val out = mutable.UnrolledBuffer.empty[ScopeInfo]

    def loop(info: ScopeInfo): Unit = info match {
      case info: Class =>
        out += info
        info.traits.reverse.foreach(loop)
        info.parent.foreach(loop)
      case info: Trait =>
        out += info
        info.traits.reverse.foreach(loop)
    }

    def overwrite(l: Seq[ScopeInfo]): Seq[ScopeInfo] = {
      val indexes = mutable.Map.empty[ScopeInfo, Int]
      l.zipWithIndex.foreach {
        case (v, idx) =>
          indexes(v) = idx
      }
      l.zipWithIndex.collect {
        case (v, idx) if indexes(v) == idx =>
          v
      }
    }

    loop(this)
    overwrite(out.toSeq)
  }
}

sealed abstract class MemberInfo extends Info {
  def owner: Info
}

final class Unavailable(val name: nir.Global) extends Info {
  def attrs: nir.Attrs =
    util.unsupported(s"unavailable ${name.show} has no attrs")

  def position: nir.SourcePosition =
    util.unsupported(s"unavailable ${name.show} has no position")
}

final class Trait(
    val attrs: nir.Attrs,
    val name: nir.Global.Top,
    val traits: Seq[Trait]
)(implicit
    val position: nir.SourcePosition
) extends ScopeInfo {
  val implementors = mutable.SortedSet.empty[Class]
  val subtraits = mutable.Set.empty[Trait]

  def targets(sig: nir.Sig): mutable.Set[nir.Global.Member] = {
    val out = mutable.Set.empty[nir.Global.Member]

    def add(cls: Class): Unit =
      if (cls.allocated) {
        cls.resolve(sig).foreach { impl => out += impl }
      }

    implementors.foreach(add)

    out
  }

  def is(info: ScopeInfo): Boolean = {
    (info eq this) || {
      info match {
        case info: Trait =>
          info.subtraits.contains(this)
        case _ =>
          info.name == nir.Rt.Object.name
      }
    }
  }
}

final class Class(
    val attrs: nir.Attrs,
    val name: nir.Global.Top,
    val parent: Option[Class],
    val traits: Seq[Trait],
    val isModule: Boolean
)(implicit val position: nir.SourcePosition)
    extends ScopeInfo {
  val implementors = mutable.SortedSet[Class](this)
  val subclasses = mutable.SortedSet.empty[Class]
  val defaultResponds = mutable.Map.empty[nir.Sig, nir.Global.Member]
  var allocations = 0
  def allocated = allocations > 0

  /** Set for classes implementing `nir.Op.Lambda` */
  var lambdaDescriptor: Option[nir.LambdaDescriptor] = None

  /** Implementation called by a class specialized for it */
  var lambdaImpl: Option[nir.Global.Member] = None

  /** Element type, for array classes only. */
  lazy val arrayElement: Option[nir.Type] = nir.Type.fromArrayClass(name)

  /** Linker-defined class of an array type, a subclass of `ObjectArray`. */
  def isSyntheticArray: Boolean = nir.Type.isSyntheticArrayClass(name)

  /** Whether classes created at runtime can extend this class, see
   *  `runtime.ArrayClasses`. True only for `ObjectArray`.
   */
  def hasRuntimeSubclasses: Boolean = name == nir.Rt.ObjectArray.name

  /** Whether every instance of this class has exactly this class. */
  def isLeaf: Boolean = subclasses.isEmpty && !hasRuntimeSubclasses

  lazy val fields: Seq[Field] = {
    val out = mutable.UnrolledBuffer.empty[Field]
    def add(info: Class): Unit = {
      info.parent.foreach(add)
      info.members.foreach {
        case info: Field => out += info
        case _           => ()
      }
    }
    add(this)
    out.toSeq
  }

  lazy val hasFinalFields: Boolean = fields.exists(_.attrs.isFinal)
  lazy val hasFinalSafePublishFields: Boolean =
    fields.exists(_.attrs.finalWithSafePublish)

  def isConstantModule(implicit
      analysis: ReachabilityAnalysis.Result
  ): Boolean = {
    val hasNoFields =
      fields.isEmpty
    val hasEmptyOrNoCtor = {
      val ctor = name.member(nir.Sig.Ctor(Seq.empty))
      analysis.infos
        .get(ctor)
        .fold[Boolean] {
          true
        } {
          case meth: Method =>
            meth.insts match {
              case Array(_: nir.Inst.Label, _: nir.Inst.Ret) =>
                true
              case _ =>
                false
            }
          case _ =>
            false
        }
    }
    val isAllowlisted =
      interflow.Allowlist.constantModules.contains(name)

    isModule && (isAllowlisted || attrs.isExtern || (hasEmptyOrNoCtor && hasNoFields))
  }
  def resolve(sig: nir.Sig): Option[nir.Global.Member] = {
    val own = responds.get(sig)
    if (own.isDefined) own else defaultResponds.get(sig)
  }
  def targets(sig: nir.Sig): mutable.Set[nir.Global.Member] = {
    val out = mutable.Set.empty[nir.Global.Member]

    def add(cls: Class): Unit =
      if (cls.allocated) {
        cls.resolve(sig).foreach { impl => out += impl }
      }

    add(this)
    subclasses.foreach(add)

    out
  }
  def is(info: ScopeInfo): Boolean = {
    (info eq this) || {
      info match {
        case info: Trait =>
          info.implementors.contains(this)
        case info: Class =>
          info.subclasses.contains(this)
      }
    }
  }
}

object Class {
  implicit val classOrdering: Ordering[Class] = new Ordering[Class] {
    override def compare(x: Class, y: Class): Int =
      nir.Global.globalOrdering.compare(x.name, y.name)
  }
}

final class Method(
    val attrs: nir.Attrs,
    val owner: Info,
    val name: nir.Global.Member,
    val ty: nir.Type.Function,
    val insts: Array[nir.Inst],
    val debugInfo: nir.Defn.Define.DebugInfo
)(implicit val position: nir.SourcePosition)
    extends MemberInfo {
  val value: nir.Val =
    if (isConcrete) {
      nir.Val.Global(name, nir.Type.Ptr)
    } else {
      nir.Val.Null
    }
  def isConcrete: Boolean =
    insts.nonEmpty
}

final class Field(
    val attrs: nir.Attrs,
    val owner: Info,
    val name: nir.Global.Member,
    val isConst: Boolean,
    val ty: nir.Type,
    val init: nir.Val
)(implicit val position: nir.SourcePosition)
    extends MemberInfo {
  lazy val index: Int =
    owner.asInstanceOf[Class].fields.indexOf(this)
}

sealed trait ReachabilityAnalysis {
  def defns: Seq[nir.Defn]
  def foundServiceProviders: FoundServiceProviders
  def isSuccessful: Boolean = this.isInstanceOf[ReachabilityAnalysis.Result]
}

object ReachabilityAnalysis {
  final class Failure(
      val defns: Seq[nir.Defn],
      val unreachable: Seq[Reach.UnreachableSymbol],
      val unsupportedFeatures: Seq[Reach.UnsupportedFeature],
      val foundServiceProviders: FoundServiceProviders
  ) extends ReachabilityAnalysis
  final class Result(
      val infos: mutable.Map[nir.Global, Info],
      val entries: Seq[nir.Global],
      val links: Seq[nir.Attr.Link],
      val linkCppRuntime: Boolean,
      val preprocessorDefinitions: Seq[nir.Attr.Define],
      val defns: Seq[nir.Defn],
      val dynsigs: Seq[nir.Sig],
      val dynimpls: Seq[nir.Global.Member],
      val resolvedVals: mutable.Map[String, nir.Val],
      val foundServiceProviders: FoundServiceProviders
  ) extends ReachabilityAnalysis {

    /** The program suspends continuations, see `nir.Attr.Define` */
    lazy val usesContinuations: Boolean =
      preprocessorDefinitions.exists(
        _.name.startsWith("__SCALANATIVE_DELIMCC_")
      )

    /** Multi-shot continuations relocate frames, see docs/contrib/nir.md */
    lazy val usesMultiShotContinuations: Boolean =
      preprocessorDefinitions.exists(
        _.name == "__SCALANATIVE_DELIMCC_MULTISHOT"
      )

    /* Each search walks every implementor of a scope; caching is safe as no
     * class is added or allocated after the analysis.
     */
    private val targetsOf = scala.collection.concurrent.TrieMap
      .empty[(ScopeInfo, nir.Sig), collection.Set[nir.Global.Member]]
    private val implsOf = scala.collection.concurrent.TrieMap
      .empty[(ScopeInfo, nir.Sig), IndexedSeq[(Class, nir.Global.Member)]]

    /** Classes of `nir.Op.Lambda`, by implementation, see LambdaClasses */
    private[scalanative] val lambdaClasses =
      scala.collection.concurrent.TrieMap.empty[nir.Global, Class]

    /** The methods a call of `sig` on a `scope` may dispatch to. */
    def targets(
        scope: ScopeInfo,
        sig: nir.Sig
    ): collection.Set[nir.Global.Member] =
      targetsOf.getOrElseUpdate((scope, sig), scope.targets(sig))

    /** The allocated implementors of a `scope` with the method each of them has
     *  for `sig`, in the order of the implementors. `ObjectArray` stands for
     *  all arrays of references and comes last: a call that tests the classes
     *  in order reaches it without a test, as classes created at runtime match
     *  none.
     */
    def implementations(
        scope: ScopeInfo,
        sig: nir.Sig
    ): IndexedSeq[(Class, nir.Global.Member)] =
      implsOf.getOrElseUpdate(
        (scope, sig), {
          val (last, others) = scope.implementors.iterator
            .filter(cls => cls.allocated && !cls.isSyntheticArray)
            .flatMap(cls => cls.resolve(sig).map(impl => (cls, impl)))
            .toIndexedSeq
            .partition(_._1.hasRuntimeSubclasses)
          others ++ last
        }
      )

    lazy val ObjectClass = infos(nir.Rt.Object.name).asInstanceOf[Class]
    lazy val StringClass = infos(nir.Rt.StringName).asInstanceOf[Class]
    lazy val StringValueField =
      infos(nir.Rt.StringValueName).asInstanceOf[Field]
    lazy val StringOffsetField =
      infos(nir.Rt.StringOffsetName).asInstanceOf[Field]
    lazy val StringCountField =
      infos(nir.Rt.StringCountName).asInstanceOf[Field]
    lazy val StringCachedHashCodeField = infos(nir.Rt.StringCachedHashCodeName)
      .asInstanceOf[Field]
    lazy val StringCoderField =
      infos(nir.Rt.StringCoderName).asInstanceOf[Field]

    private[scalanative] object references {
      // Currently unused, useful for debugging
      @scala.annotation.nowarn("msg=Non local returns are no longer supported")
      def pathBetween(
          symbol: nir.Global.Member,
          from: nir.Global.Member
      ): Option[List[nir.Global.Member]] = {
        val todo = mutable.Queue(List(from)) // Queue stores paths
        val visited = mutable.HashSet.empty[nir.Global.Member]

        while (todo.nonEmpty) {
          val path = todo.dequeue()
          val current = path.last

          if (visited.add(current)) {
            methodDirectSymbolRefs.get(current).foreach { neighbors =>
              neighbors.foreach { neighbor =>
                val newPath = path :+ neighbor
                if (neighbor == symbol) return Some(newPath)
                todo.enqueue(newPath)
              }
            }
          }
        }
        None
      }

      def isSelfRecursive(symbol: nir.Global.Member): Boolean =
        recursive.contains(symbol)

      /* The symbols that reach themselves: the ones that refer to themselves
       * and the members of the strongly connected components of the graph
       * that have more of them (Tarjan's algorithm, with an explicit stack).
       */
      private lazy val recursive: collection.Set[nir.Global.Member] = {
        type Symbol = nir.Global.Member
        val refs = methodDirectSymbolRefs
        val result = mutable.HashSet.empty[Symbol]
        // The order of discovery and the first symbol each one reaches back
        val index = mutable.HashMap.empty[Symbol, Int]
        val lowest = mutable.HashMap.empty[Symbol, Int]
        // Discovered symbols whose component is not complete yet
        val open = mutable.ArrayBuffer.empty[Symbol]
        val isOpen = mutable.HashSet.empty[Symbol]
        // The path of the search, with the references left to follow
        val path = mutable.ArrayBuffer.empty[Symbol]
        val pending = mutable.ArrayBuffer.empty[Iterator[Symbol]]

        def enter(symbol: Symbol): Unit = {
          index(symbol) = index.size
          lowest(symbol) = index(symbol)
          open += symbol
          isOpen += symbol
          path += symbol
          pending += refs.getOrElse(symbol, Set.empty[Symbol]).iterator
        }

        refs.keysIterator.filterNot(index.contains).foreach { root =>
          enter(root)
          while (path.nonEmpty) {
            val symbol = path.last
            if (pending.last.hasNext) {
              val ref = pending.last.next()
              if (ref == symbol) result += symbol
              if (!index.contains(ref)) enter(ref)
              else if (isOpen(ref))
                lowest(symbol) = math.min(lowest(symbol), index(ref))
            } else {
              path.remove(path.length - 1)
              pending.remove(pending.length - 1)
              if (path.nonEmpty)
                lowest(path.last) = math.min(lowest(path.last), lowest(symbol))
              if (lowest(symbol) == index(symbol)) {
                // The component is what was discovered from the symbol on
                val start = open.lastIndexOf(symbol)
                val size = open.length - start
                (start until open.length).foreach { idx =>
                  isOpen -= open(idx)
                  if (size > 1) result += open(idx)
                }
                open.remove(start, size)
              }
            }
          }
        }
        result
      }

      // Graph of direct references between symbols
      lazy val methodDirectSymbolRefs
          : Map[nir.Global.Member, Set[nir.Global.Member]] = {
        val buf = collection.immutable.HashMap
          .newBuilder[nir.Global.Member, Set[nir.Global.Member]]
        buf.sizeHint(defns.size)

        defns.foreach { defn =>
          infos.get(defn.name).foreach {
            case method: linker.Method =>
              val symbols = mutable.Set.empty[nir.Global.Member]
              new nir.Traverse {
                override def onVal(value: nir.Val): Unit = value match {
                  case nir.Val.Global(sym: nir.Global.Member, _) =>
                    symbols += sym
                  case _ => super.onVal(value)
                }
                override def onOp(op: nir.Op): Unit = op match {
                  case nir.Op.Method(v, sig) =>
                    v.ty match {
                      case owner: nir.Type.RefKind =>
                        symbols += owner.className.member(sig)
                      case _ => ()
                    }
                  case _ => super.onOp(op)
                }
              }.onInsts(method.insts)
              buf += ((method.name, symbols.toSet))
            case _ => ()
          }
        }
        buf.result()
      }
    }
  }
}
