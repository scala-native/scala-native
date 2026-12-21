package scala.scalanative
package codegen

import scala.collection.mutable

import scalanative.linker._

/** Finds capturing lambdas which never escape the method creating them, using
 *  on-demand call summaries per (method, parameter, shape class).
 */
private[codegen] object LambdaEscapeAnalysis {

  /** Per method: stack allocatable lambdas and their classes */
  def apply(
      analysis: ReachabilityAnalysis.Result
  ): Map[nir.Global, Map[nir.Local, Class]] =
    new Impl()(analysis).run()

  private sealed trait Key
  private final case class ParamKey(method: nir.Global, idx: Int, shape: Class)
      extends Key
  private final case class SiteKey(
      method: nir.Global,
      local: nir.Local,
      shape: Class
  ) extends Key

  private final case class Result(escapes: Boolean, flowsToResult: Boolean) {
    def isWorseThan(other: Result): Boolean =
      (escapes && !other.escapes) || (flowsToResult && !other.flowsToResult)
  }
  private val NoEscape = Result(escapes = false, flowsToResult = false)
  private val Escapes = Result(escapes = true, flowsToResult = false)

  /** Per-method information independent of the query */
  private final class MethodInfo(val insts: Array[nir.Inst]) {
    val params: Seq[nir.Val.Local] =
      insts.head.asInstanceOf[nir.Inst.Label].params

    private val parent = mutable.HashMap.empty[nir.Local, nir.Local]
    def find(l: nir.Local): nir.Local = parent.get(l) match {
      case None    => l
      case Some(p) =>
        val root = find(p)
        parent(l) = root
        root
    }
    private def union(a: nir.Local, b: nir.Local): Unit = {
      val ra = find(a)
      val rb = find(b)
      if (ra != rb) parent(ra) = rb
    }

    val methodPtrs = mutable.HashMap.empty[nir.Local, nir.Op.Method]
    // Locals passed as arguments of non-entry blocks
    private val phiArgs = mutable.HashSet.empty[nir.Local]

    locally {
      val labelParams = mutable.HashMap.empty[nir.Local, Seq[nir.Val.Local]]
      insts.foreach {
        case nir.Inst.Label(id, params) => labelParams(id) = params
        case _                          => ()
      }
      def onNext(next: nir.Next): Unit = next match {
        case nir.Next.Label(target, args) =>
          labelParams.get(target).foreach { params =>
            params.zip(args).foreach {
              case (param, nir.Val.Local(arg, _)) =>
                union(param.id, arg)
                phiArgs += arg
              case _ => ()
            }
          }
        case nir.Next.Unwind(_, next) => onNext(next)
        case nir.Next.Case(_, next)   => onNext(next)
        case _                        => ()
      }
      insts.foreach {
        case nir.Inst.Let(n, op, unwind) =>
          onNext(unwind)
          op match {
            case op: nir.Op.Method                 => methodPtrs(n) = op
            case nir.Op.Copy(nir.Val.Local(v, _))  => union(n, v)
            case nir.Op.As(_, nir.Val.Local(v, _)) => union(n, v)
            case nir.Op.Conv(nir.Conv.Bitcast, _, nir.Val.Local(v, _)) =>
              union(n, v)
            // Derived pointers alias the object
            case nir.Op.Elem(_, nir.Val.Local(v, _), _) => union(n, v)
            case _                                      => ()
          }
        case nir.Inst.Jump(next)                => onNext(next)
        case nir.Inst.If(_, thenp, elsep)       => onNext(thenp); onNext(elsep)
        case nir.Inst.Switch(_, default, cases) =>
          onNext(default); cases.foreach(onNext)
        case nir.Inst.Throw(_, unwind)    => onNext(unwind)
        case nir.Inst.Unreachable(unwind) => onNext(unwind)
        case _                            => ()
      }
    }
    lazy val phiRoots: Set[nir.Local] = phiArgs.iterator.map(find).toSet

    /** Indices of the instructions using a value, by its alias class */
    private lazy val uses: collection.Map[nir.Local, Array[Int]] = {
      val builders =
        mutable.HashMap.empty[nir.Local, mutable.ArrayBuilder.ofInt]
      val seen = mutable.HashSet.empty[nir.Local]
      var idx = 0
      val collect = new nir.Traverse {
        override def onVal(value: nir.Val): Unit = value match {
          case nir.Val.Local(id, _) =>
            val root = find(id)
            if (seen.add(root))
              builders.getOrElseUpdate(
                root,
                new mutable.ArrayBuilder.ofInt
              ) += idx
          case other => super.onVal(other)
        }
      }
      while (idx < insts.length) {
        seen.clear()
        insts(idx) match {
          case nir.Inst.Let(_, op, _) => collect.onOp(op)
          case nir.Inst.Ret(v)        => collect.onVal(v)
          case nir.Inst.Throw(v, _)   => collect.onVal(v)
          case _                      => ()
        }
        idx += 1
      }
      builders.map { case (root, b) => root -> b.result() }
    }
    def usesOf(root: nir.Local): Array[Int] =
      uses.getOrElse(root, Array.emptyIntArray)
  }

  /** Locals in the value, also those nested in aggregates */
  private def localsOf(value: nir.Val): Set[nir.Local] = {
    val locals = Set.newBuilder[nir.Local]
    new nir.Traverse {
      override def onVal(value: nir.Val): Unit = value match {
        case nir.Val.Local(id, _) => locals += id
        case other                => super.onVal(other)
      }
    }.onVal(value)
    locals.result()
  }

  private final class Impl(implicit analysis: ReachabilityAnalysis.Result) {
    private def methodOf(name: nir.Global): Option[Method] =
      analysis.infos.get(name).collect {
        case meth: Method if meth.isConcrete => meth
      }
    private val infos = mutable.HashMap.empty[nir.Global, MethodInfo]
    private def infoOf(name: nir.Global) =
      infos.getOrElseUpdate(name, new MethodInfo(methodOf(name).get.insts))

    private val results = mutable.HashMap.empty[Key, Result]
    private val dependents = mutable.HashMap.empty[Key, mutable.Set[Key]]
    private val worklist = mutable.Queue.empty[Key]
    private val queued = mutable.HashSet.empty[Key]
    private def enqueue(key: Key): Unit =
      if (queued.add(key)) worklist += key

    /* Methods we don't reason about, values passed to them always escape */
    private def isOpaque(name: nir.Global): Boolean = {
      val owner = name.top.id
      methodOf(name).forall(_.attrs.isExtern) ||
        owner.startsWith("scala.scalanative.runtime.Intrinsics") ||
        owner.startsWith("scala.scalanative.runtime.monitor") ||
        owner.startsWith("scala.scalanative.unsafe") ||
        owner.startsWith("scala.scalanative.runtime.ffi")
    }

    def run(): Map[nir.Global, Map[nir.Local, Class]] = {
      // Sites with the class they instantiate
      val sites = mutable.ArrayBuffer.empty[(SiteKey, Class)]
      analysis.defns.foreach {
        case defn: nir.Defn.Define =>
          defn.insts.foreach {
            case nir.Inst.Let(n, nir.Op.Lambda(desc, impl, captures), _)
                if captures.nonEmpty =>
              val cls = LambdaClasses.classOf(analysis, desc, impl.name)
              val ClassRef(shape) = desc.className: @unchecked
              sites += SiteKey(defn.name, n, shape) -> cls
            case _ => ()
          }
        case _ => ()
      }
      sites.foreach { case (site, _) => enqueue(site) }

      while (worklist.nonEmpty) {
        val key = worklist.dequeue()
        queued -= key
        val result = evaluate(key)
        val previous = results.getOrElse(key, NoEscape)
        if (result.isWorseThan(previous)) {
          results(key) = result
          dependents.get(key).foreach(_.foreach(enqueue))
        }
      }

      sites.iterator
        .filterNot { case (site, _) => results.contains(site) }
        .toSeq
        .groupBy(_._1.method)
        .map {
          case (method, sites) =>
            method -> sites.map { case (site, cls) => site.local -> cls }.toMap
        }
    }

    private def query(key: ParamKey, requester: Key): Result = {
      dependents.getOrElseUpdate(
        key,
        { enqueue(key); mutable.HashSet.empty }
      ) += requester
      results.getOrElse(key, NoEscape)
    }

    private def evaluate(key: Key): Result = {
      val (method, startLocal, shape, isSite) = key match {
        case ParamKey(method, idx, shape) =>
          val params = infoOf(method).params
          if (idx >= params.size) return Escapes
          (method, params(idx).id, shape, false)
        case SiteKey(method, local, shape) => (method, local, shape, true)
      }
      val info = infoOf(method)
      import info.find

      // Alias classes of the value, each visited once
      val tracked = mutable.HashSet.empty[nir.Local]
      val pending = mutable.Queue.empty[nir.Local]
      var escapes = false
      var flowsToResult = false
      // Call results which may alias other objects
      val mayAliasOthers = mutable.HashSet.empty[nir.Local]
      def escape(): Unit = escapes = true
      def track(local: nir.Local): Unit = {
        val root = find(local)
        if (tracked.add(root)) {
          pending += root
          // A site's slot is reused by its next execution
          if (isSite && info.phiRoots.contains(root)) escape()
        }
      }
      track(startLocal)
      def isTracked(v: nir.Val): Boolean = v match {
        case nir.Val.Local(id, _) => tracked.contains(find(id))
        case _                    => false
      }

      def onCall(result: nir.Local, ptr: nir.Val, args: Seq[nir.Val]): Unit = {
        val trackedArgs = args.zipWithIndex.filter {
          case (a, _) => isTracked(a)
        }
        val targets: Option[Seq[nir.Global]] = ptr match {
          case nir.Val.Global(name, _) => Some(name :: Nil)
          case nir.Val.Local(id, _)    =>
            info.methodPtrs.get(id).flatMap {
              case nir.Op.Method(obj, sig) =>
                def declared = obj.ty match {
                  case ty: nir.Type.RefKind =>
                    ScopeRef
                      .unapply(ty.className)
                      .map(analysis.targets(_, sig).toSeq)
                  case _ => None
                }
                obj match {
                  case nir.Val.Local(id, _) if isTracked(obj) =>
                    // Any allocated class of the shape, specialized ones included
                    val own = analysis.targets(shape, sig).toSeq
                    // A merged receiver may be another object
                    val root = find(id)
                    if (!info.phiRoots.contains(root) &&
                        !mayAliasOthers.contains(root)) Some(own)
                    else declared.map(other => (own ++ other).distinct)
                  case _ => declared
                }
            }
          case _ => None
        }
        targets match {
          case None =>
            escape()
          case Some(targets) =>
            targets.iterator.takeWhile(_ => !escapes).foreach { target =>
              if (isOpaque(target)) escape()
              else
                trackedArgs.foreach {
                  case (_, idx) =>
                    val calleeKey = ParamKey(target, idx, shape)
                    val res = query(calleeKey, key)
                    if (res.escapes) escape()
                    if (res.flowsToResult) {
                      mayAliasOthers += find(result)
                      track(result)
                    }
                }
            }
        }
      }

      def escapeIfUses(v: nir.Val): Unit =
        if (localsOf(v).exists(l => tracked.contains(find(l)))) escape()

      def onUse(inst: nir.Inst): Unit = inst match {
        case nir.Inst.Let(n, op, _) =>
          op match {
            case nir.Op.Call(_, ptr, args) =>
              // Nested in an aggregate argument or used as the callee
              if (!args.exists(isTracked)) escape()
              else onCall(n, ptr, args)
            // Aliasing ops, handled by MethodInfo
            case _: nir.Op.Copy | _: nir.Op.As | _: nir.Op.Elem |
                nir.Op.Conv(nir.Conv.Bitcast, _, _) =>
              ()
            // Uses not leaking the object
            case _: nir.Op.Fieldload | _: nir.Op.Method | _: nir.Op.Dynmethod |
                _: nir.Op.Is | _: nir.Op.Comp | _: nir.Op.Arraylength |
                _: nir.Op.Arrayload | _: nir.Op.Load | _: nir.Op.Unbox |
                _: nir.Op.Module | _: nir.Op.Classalloc | _: nir.Op.SizeOf |
                _: nir.Op.AlignmentOf | _: nir.Op.Var | _: nir.Op.Varload |
                _: nir.Op.Fence =>
              ()
            case nir.Op.Fieldstore(_, _, _, value) => escapeIfUses(value)
            case nir.Op.Arraystore(_, _, _, value) => escapeIfUses(value)
            case nir.Op.Varstore(_, value)         => escapeIfUses(value)
            case nir.Op.Store(_, _, value, _)      => escapeIfUses(value)
            case _                                 => escape()
          }
        case nir.Inst.Ret(v) =>
          if (isSite || !isTracked(v)) escape()
          else flowsToResult = true
        case _ => escape()
      }

      while (pending.nonEmpty && !escapes) {
        val uses = info.usesOf(pending.dequeue())
        var i = 0
        while (i < uses.length && !escapes) {
          onUse(info.insts(uses(i)))
          i += 1
        }
      }

      Result(escapes, flowsToResult && !escapes)
    }
  }
}
