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
  ): Map[nir.Global, nir.LocalMap[Class]] =
    new Impl()(analysis).run()

  private sealed trait Key
  // Hashed often by the worklist maps, the synthetic hashCode would box fields
  private final case class ParamKey(method: nir.Global, idx: Int, shape: Class)
      extends Key {
    override val hashCode: Int = (method.## * 31 + idx) * 31 + shape.##
  }
  private final case class SiteKey(
      method: nir.Global,
      local: nir.Local,
      shape: Class
  ) extends Key {
    override val hashCode: Int =
      (method.## * 31 + java.lang.Long.hashCode(local.id)) * 31 + shape.##
  }

  private final case class Result(escapes: Boolean, flowsToResult: Boolean) {
    def isWorseThan(other: Result): Boolean =
      (escapes && !other.escapes) || (flowsToResult && !other.flowsToResult)
  }
  private val NoEscape = Result(escapes = false, flowsToResult = false)
  private val Escapes = Result(escapes = true, flowsToResult = false)

  /** Per-method information independent of the query. Locals are numbered
   *  densely, their alias classes (union-find roots) index plain arrays.
   */
  private final class MethodInfo(val insts: Array[nir.Inst]) {
    val params: Seq[nir.Val.Local] =
      insts.head.asInstanceOf[nir.Inst.Label].params

    private val index = nir.LocalMap.empty[Integer]
    private val labelParams = nir.LocalMap.empty[Seq[nir.Val.Local]]
    val methodPtrs = nir.LocalMap.empty[nir.Op.Method]

    locally {
      def define(local: nir.Local): Unit =
        if (!index.contains(local)) index(local) = index.size
      def defineUnwind(next: nir.Next): Unit = next match {
        case nir.Next.Unwind(exc, _) => define(exc.id)
        case _                       => ()
      }
      var i = 0
      while (i < insts.length) {
        insts(i) match {
          case nir.Inst.Label(id, params) =>
            labelParams(id) = params
            params.foreach(p => define(p.id))
          case nir.Inst.Let(n, _, unwind) =>
            define(n)
            defineUnwind(unwind)
          case nir.Inst.Throw(_, unwind)    => defineUnwind(unwind)
          case nir.Inst.Unreachable(unwind) => defineUnwind(unwind)
          case _                            => ()
        }
        i += 1
      }
    }
    private val size = index.size

    /** Index of a local defined in the method, -1 otherwise */
    private def indexOf(local: nir.Local): Int = {
      val i = index.getOrNull(local)
      if (i eq null) -1 else i.intValue
    }

    private val parent = {
      val parent = new Array[Int](size)
      var i = 0
      while (i < size) { parent(i) = i; i += 1 }
      parent
    }
    private def find(i: Int): Int = {
      var x = i
      while (parent(x) != x) {
        parent(x) = parent(parent(x))
        x = parent(x)
      }
      x
    }
    private def union(a: Int, b: Int): Unit =
      if (a >= 0 && b >= 0) {
        val ra = find(a)
        val rb = find(b)
        if (ra != rb) parent(ra) = rb
      }

    /** Alias class of a local, -1 if it is not defined in the method */
    def root(local: nir.Local): Int = {
      val i = indexOf(local)
      if (i < 0) i else find(i)
    }

    // Locals passed as arguments of non-entry blocks
    private val phiArgs = new mutable.BitSet(size)

    locally {
      def alias(n: nir.Local, v: nir.Local): Unit =
        union(indexOf(n), indexOf(v))
      def onNext(next: nir.Next): Unit = next match {
        case nir.Next.Label(target, args) =>
          val params = labelParams.getOrNull(target)
          if (params != null) {
            val ps = params.iterator
            val as = args.iterator
            while (ps.hasNext && as.hasNext) {
              val param = ps.next()
              as.next() match {
                case nir.Val.Local(arg, _) =>
                  val i = indexOf(arg)
                  if (i >= 0) {
                    union(indexOf(param.id), i)
                    phiArgs += i
                  }
                case _ => ()
              }
            }
          }
        case nir.Next.Unwind(_, next) => onNext(next)
        case nir.Next.Case(_, next)   => onNext(next)
        case _                        => ()
      }
      var i = 0
      while (i < insts.length) {
        insts(i) match {
          case nir.Inst.Let(n, op, unwind) =>
            onNext(unwind)
            op match {
              case op: nir.Op.Method                 => methodPtrs(n) = op
              case nir.Op.Copy(nir.Val.Local(v, _))  => alias(n, v)
              case nir.Op.As(_, nir.Val.Local(v, _)) => alias(n, v)
              case nir.Op.Conv(nir.Conv.Bitcast, _, nir.Val.Local(v, _)) =>
                alias(n, v)
              // Derived pointers alias the object
              case nir.Op.Elem(_, nir.Val.Local(v, _), _) => alias(n, v)
              case _                                      => ()
            }
          case nir.Inst.Jump(next)          => onNext(next)
          case nir.Inst.If(_, thenp, elsep) => onNext(thenp); onNext(elsep)
          case nir.Inst.Switch(_, default, cases) =>
            onNext(default); cases.foreach(onNext)
          case nir.Inst.Throw(_, unwind)    => onNext(unwind)
          case nir.Inst.Unreachable(unwind) => onNext(unwind)
          case _                            => ()
        }
        i += 1
      }
    }

    private lazy val phiRoots = {
      val roots = new mutable.BitSet(size)
      phiArgs.foreach(i => roots += find(i))
      roots
    }
    def isPhiRoot(root: Int): Boolean = phiRoots.contains(root)

    /** Indices of the instructions using a value, by its alias class */
    private lazy val uses: Array[Array[Int]] = {
      val builders = new Array[mutable.ArrayBuilder.ofInt](size)
      // Last instruction recorded for an alias class, records each use once
      val lastUse = new Array[Int](size)
      java.util.Arrays.fill(lastUse, -1)
      var idx = 0
      val collect = new nir.Traverse {
        override def onVal(value: nir.Val): Unit = value match {
          case nir.Val.Local(id, _) =>
            val r = root(id)
            if (r >= 0 && lastUse(r) != idx) {
              lastUse(r) = idx
              if (builders(r) == null)
                builders(r) = new mutable.ArrayBuilder.ofInt
              builders(r) += idx
            }
          case other => super.onVal(other)
        }
      }
      while (idx < insts.length) {
        insts(idx) match {
          case nir.Inst.Let(_, op, _) => collect.onOp(op)
          case nir.Inst.Ret(v)        => collect.onVal(v)
          case nir.Inst.Throw(v, _)   => collect.onVal(v)
          case _                      => ()
        }
        idx += 1
      }
      val uses = new Array[Array[Int]](size)
      var r = 0
      while (r < size) {
        val b = builders(r)
        uses(r) = if (b == null) Array.emptyIntArray else b.result()
        r += 1
      }
      uses
    }
    def usesOf(root: Int): Array[Int] = uses(root)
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
    private val opaque = mutable.HashMap.empty[nir.Global, Boolean]
    private def isOpaque(name: nir.Global): Boolean =
      opaque.getOrElseUpdate(
        name, {
          val owner = name.top.id
          methodOf(name).forall(_.attrs.isExtern) ||
            owner.startsWith("scala.scalanative.runtime.Intrinsics") ||
            owner.startsWith("scala.scalanative.runtime.monitor") ||
            owner.startsWith("scala.scalanative.unsafe") ||
            owner.startsWith("scala.scalanative.runtime.ffi")
        }
      )

    def run(): Map[nir.Global, nir.LocalMap[Class]] = {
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

      val byMethod = mutable.HashMap.empty[nir.Global, nir.LocalMap[Class]]
      sites.foreach {
        case (site, cls) =>
          if (!results.contains(site))
            byMethod
              .getOrElseUpdate(site.method, nir.LocalMap.empty[Class])
              .update(site.local, cls)
      }
      byMethod.toMap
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

      // Alias classes of the value, each visited once
      val tracked = new mutable.BitSet
      var pending = new Array[Int](8)
      var pendingSize = 0
      var escapes = false
      var flowsToResult = false
      // Call results which may alias other objects
      val mayAliasOthers = new mutable.BitSet
      def escape(): Unit = escapes = true
      def track(local: nir.Local): Unit = {
        val root = info.root(local)
        if (root < 0) escape()
        else if (tracked.add(root)) {
          if (pendingSize == pending.length)
            pending = java.util.Arrays.copyOf(pending, pendingSize * 2)
          pending(pendingSize) = root
          pendingSize += 1
          // A site's slot is reused by its next execution
          if (isSite && info.isPhiRoot(root)) escape()
        }
      }
      track(startLocal)
      def isTracked(v: nir.Val): Boolean = v match {
        case nir.Val.Local(id, _) =>
          val root = info.root(id)
          root >= 0 && tracked.contains(root)
        case _ => false
      }

      def onCall(result: nir.Local, ptr: nir.Val, args: Seq[nir.Val]): Unit = {
        val targets: Option[collection.Iterable[nir.Global]] = ptr match {
          case nir.Val.Global(name, _) => Some(name :: Nil)
          case nir.Val.Local(id, _)    =>
            info.methodPtrs.getOrNull(id) match {
              case nir.Op.Method(obj, sig) =>
                def declared = obj.ty match {
                  case ty: nir.Type.RefKind =>
                    ScopeRef.unapply(ty.className).map(analysis.targets(_, sig))
                  case _ => None
                }
                obj match {
                  case nir.Val.Local(id, _) if isTracked(obj) =>
                    // Any allocated class of the shape, specialized ones included
                    val own = analysis.targets(shape, sig)
                    // A merged receiver may be another object
                    val root = info.root(id)
                    if (!info.isPhiRoot(root) && !mayAliasOthers.contains(root))
                      Some(own)
                    else declared.map(own ++ _)
                  case _ => declared
                }
              case null => None
            }
          case _ => None
        }
        targets match {
          case None          => escape()
          case Some(targets) =>
            val ts = targets.iterator
            while (ts.hasNext && !escapes) {
              val target = ts.next()
              if (isOpaque(target)) escape()
              else {
                val as = args.iterator
                var idx = 0
                while (as.hasNext && !escapes) {
                  if (isTracked(as.next())) {
                    val res = query(ParamKey(target, idx, shape), key)
                    if (res.escapes) escape()
                    if (res.flowsToResult) {
                      val root = info.root(result)
                      if (root >= 0) mayAliasOthers += root
                      track(result)
                    }
                  }
                  idx += 1
                }
              }
            }
        }
      }

      // Also values nested in aggregates
      def usesTracked(v: nir.Val): Boolean = v match {
        case _: nir.Val.Local              => isTracked(v)
        case nir.Val.StructValue(values)   => values.exists(usesTracked)
        case nir.Val.ArrayValue(_, values) => values.exists(usesTracked)
        case nir.Val.Const(v)              => usesTracked(v)
        case _                             => false
      }
      def escapeIfUses(v: nir.Val): Unit = if (usesTracked(v)) escape()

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
                _: nir.Op.Fence | _: nir.Op.AtomicLoad |
                _: nir.Op.AtomicFence =>
              ()
            case nir.Op.Fieldstore(_, _, _, value)  => escapeIfUses(value)
            case nir.Op.Arraystore(_, _, _, value)  => escapeIfUses(value)
            case nir.Op.Varstore(_, value)          => escapeIfUses(value)
            case nir.Op.Store(_, _, value, _, _, _) => escapeIfUses(value)
            case _                                  => escape()
          }
        case nir.Inst.Ret(v) =>
          if (isSite || !isTracked(v)) escape()
          else flowsToResult = true
        case _ => escape()
      }

      while (pendingSize > 0 && !escapes) {
        pendingSize -= 1
        val uses = info.usesOf(pending(pendingSize))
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
