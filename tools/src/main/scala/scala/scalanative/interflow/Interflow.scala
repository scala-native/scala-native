package scala.scalanative
package interflow

import java.util.function.Supplier

import scala.collection.mutable
import scala.concurrent._

import scala.scalanative.codegen.PlatformInfo
import scala.scalanative.linker._
import scala.scalanative.nir.Defn.Define.DebugInfo
import scala.scalanative.util.ScopedVar

private[scalanative] class Interflow(val config: build.Config)(implicit
    val analysis: ReachabilityAnalysis.Result
) extends Visit
    with Opt
    with NoOpt
    with Eval
    with Combine
    with Inline
    with PolyInline
    with Intrinsics
    with Log {
  implicit val platform: PlatformInfo = PlatformInfo(config)

  private val originals = {
    val out = mutable.Map.empty[nir.Global, nir.Defn]
    analysis.defns.foreach { defn => out(defn.name) = defn }
    out
  }

  private val todo = mutable.Queue.empty[nir.Global.Member]
  private val done = mutable.Map.empty[nir.Global.Member, nir.Defn.Define]
  private val started = mutable.Set.empty[nir.Global.Member]
  private val denylist = mutable.Set.empty[nir.Global.Member]
  private val reached =
    java.util.concurrent.ConcurrentHashMap.newKeySet[nir.Global.Member]()
  private val modulePurity = mutable.Map.empty[nir.Global.Top, Boolean]

  import Interflow.SymbolsStack

  def currentFreshScope = freshScopeTl.get()
  private val freshScopeTl =
    ThreadLocal.withInitial(() => new ScopedVar[nir.Fresh])

  def currentLexicalScopes = lexicalScopesTl.get()
  private val lexicalScopesTl = ThreadLocal.withInitial(() =>
    new ScopedVar[mutable.UnrolledBuffer[DebugInfo.LexicalScope]]
  )

  private val inliningBacktraceTl =
    ThreadLocal.withInitial(() => new SymbolsStack())
  private val contextTl =
    ThreadLocal.withInitial(() => List.empty[String])
  private val mergeProcessorTl =
    ThreadLocal.withInitial(() => List.empty[MergeProcessor])
  private val blockFreshTl =
    ThreadLocal.withInitial(() => List.empty[nir.Fresh])

  def hasOriginal(name: nir.Global.Member): Boolean =
    originals.contains(name) && originals(name).isInstanceOf[nir.Defn.Define]
  def getOriginal(name: nir.Global.Member): nir.Defn.Define =
    originals(name).asInstanceOf[nir.Defn.Define]
  def maybeOriginal(name: nir.Global.Member): Option[nir.Defn.Define] =
    originals.get(name).collect { case defn: nir.Defn.Define => defn }

  def popTodo(): nir.Global =
    todo.synchronized {
      if (todo.isEmpty) {
        nir.Global.None
      } else {
        todo.dequeue()
      }
    }
  def pushTodo(name: nir.Global.Member): Unit =
    if (reached.add(name)) todo.synchronized { todo.enqueue(name) }

  private val visitedTargets = java.util.concurrent.ConcurrentHashMap
    .newKeySet[(linker.ScopeInfo, nir.Sig, Boolean)]()

  /** True only the first time it is asked for a `scope`, `sig` and kind of
   *  visit: call sites of widely implemented methods have thousands of targets,
   *  visiting them once is enough.
   */
  def shallVisitTargets(
      scope: linker.ScopeInfo,
      sig: nir.Sig,
      asEntries: Boolean
  ): Boolean =
    visitedTargets.add((scope, sig, asEntries))

  def allTodo(): Seq[nir.Global.Member] =
    todo.synchronized {
      todo.toSeq
    }

  def isDone(name: nir.Global.Member): Boolean =
    done.synchronized {
      done.contains(name)
    }
  def setDone(name: nir.Global.Member, value: nir.Defn.Define) =
    done.synchronized {
      done(name) = value
    }
  def dropDone(name: nir.Global.Member): Unit =
    done.synchronized {
      done -= name
    }
  def getDone(name: nir.Global.Member): nir.Defn.Define =
    done.synchronized {
      done(name)
    }
  def maybeDone(name: nir.Global.Member): Option[nir.Defn.Define] =
    done.synchronized {
      done.get(name)
    }

  def hasStarted(name: nir.Global.Member): Boolean =
    started.synchronized {
      started.contains(name)
    }
  def markStarted(name: nir.Global.Member): Unit =
    started.synchronized {
      started += name
    }

  def isDenylisted(name: nir.Global.Member): Boolean =
    denylist.synchronized {
      denylist.contains(name)
    }
  def markDenylisted(name: nir.Global.Member): Unit =
    denylist.synchronized {
      denylist += name
    }

  def hasModulePurity(name: nir.Global.Top): Boolean =
    modulePurity.synchronized {
      modulePurity.contains(name)
    }
  def setModulePurity(name: nir.Global.Top, value: Boolean): Unit =
    modulePurity.synchronized {
      modulePurity(name) = value
    }
  def getModulePurity(name: nir.Global.Top): Boolean =
    modulePurity.synchronized {
      modulePurity(name)
    }

  def contextDepth(): Int =
    contextTl.get.size
  def hasContext(value: String): Boolean =
    contextTl.get.contains(value)
  def pushContext(value: String): Unit =
    contextTl.set(value :: contextTl.get)
  def popContext(): Unit =
    contextTl.set(contextTl.get.tail)

  def inliningBacktrace: SymbolsStack =
    inliningBacktraceTl.get

  def mergeProcessor: MergeProcessor =
    mergeProcessorTl.get.head
  def pushMergeProcessor(value: MergeProcessor): Unit =
    mergeProcessorTl.set(value :: mergeProcessorTl.get)
  def popMergeProcessor(): Unit =
    mergeProcessorTl.set(mergeProcessorTl.get.tail)

  def blockFresh: nir.Fresh =
    blockFreshTl.get.head
  def pushBlockFresh(value: nir.Fresh): Unit =
    blockFreshTl.set(value :: blockFreshTl.get)
  def popBlockFresh(): Unit =
    blockFreshTl.set(blockFreshTl.get.tail)

  // Keeps the order of the input: relinking takes the order of each class's
  // fields, and so the object layout, from the order of these definitions.
  def result(): Seq[nir.Defn] = {
    val optimized = analysis.defns.map { defn =>
      defn.name match {
        case name: nir.Global.Member => done.getOrElse(name, defn)
        case _                       => defn
      }
    }
    optimized ++ done.valuesIterator.filterNot(d => originals.contains(d.name))
  }

  protected def mode: build.Mode = config.compilerConfig.mode

}

object Interflow {

  // Not thread-safe, each thread shall contain its own stack
  // Not an inner class: an instance outlives the Interflow in a thread local
  // of a pooled thread, and would keep the whole optimized program alive.
  private[interflow] class SymbolsStack {
    // Each method being inlined, with the classes of the lambdas passed to it
    private var state: List[(nir.Global.Member, Seq[nir.Global])] = Nil
    private var cachedSize = 0

    def tracked[T](symbol: nir.Global.Member, lambdas: Seq[nir.Global])(
        block: => T
    ): T = {
      state = (symbol, lambdas) :: state
      cachedSize += 1
      try block
      finally {
        state = state.tail
        cachedSize -= 1
      }
    }
    def size = cachedSize
    def contains(symbol: nir.Global.Member, lambdas: Seq[nir.Global]): Boolean =
      state.exists { case (s, l) => s == symbol && l == lambdas }
    def contains(symbol: nir.Global.Member): Boolean =
      state.exists { case (s, _) => s == symbol }
  }

  def optimize(config: build.Config, analysis: ReachabilityAnalysis.Result)(
      implicit ec: ExecutionContext
  ): Future[Seq[nir.Defn]] = {
    val interflow = new Interflow(config)(analysis)
    interflow.visitEntries()
    interflow
      .visitLoop()
      .map(_ => interflow.result())
  }

  private[scalanative] def hasMethodsWithTargetFeatures(
      analysis: ReachabilityAnalysis.Result
  ): Boolean = analysis.defns.exists(_.attrs.targetFeatures.nonEmpty)

  /** Used instead of `optimize` when the optimizer is disabled. Methods with
   *  target features cannot call ones that take or return vectors the CPU may
   *  have no registers for, see [[codegen.VectorPassing]]. Operations on
   *  vectors are such methods, so they have to be inlined in every build.
   */
  private[scalanative] def inlineIntoMethodsWithTargetFeatures(
      config: build.Config,
      analysis: ReachabilityAnalysis.Result
  )(implicit ec: ExecutionContext): Future[Seq[nir.Defn]] = {
    // Debug builds inline only what has to be, and visit methods independently
    // of each other
    val interflow = new Interflow(
      config.withCompilerConfig(_.withMode(build.Mode.Debug))
    )(analysis)
    analysis.defns.foreach {
      case defn: nir.Defn.Define if defn.attrs.targetFeatures.nonEmpty =>
        interflow.visitRoot(defn.name)
      case _ => ()
    }
    interflow
      .visitLoop()
      .map(_ => interflow.result())
  }

  private[scalanative] object LLVMIntrinsics {
    private val externAttrs = nir.Attrs.None.withIsExtern(true)
    private val LLVMI =
      nir.Global.Top("scala.scalanative.runtime.LLVMIntrinsics$")
    private def llvmIntrinsic(id: String) =
      nir.Val.Global(LLVMI.member(nir.Sig.Extern(id)), nir.Type.Ptr)

    val StackSave = llvmIntrinsic("llvm.stacksave")
    val StackSaveSig = nir.Type.Function(Nil, nir.Type.Ptr)

    val StackRestore = llvmIntrinsic("llvm.stackrestore")
    val StackRestoreSig = nir.Type.Function(Seq(nir.Type.Ptr), nir.Type.Unit)
  }

  private[scalanative] val depends: Seq[nir.Global] = Seq(
    LLVMIntrinsics.StackSave.name,
    LLVMIntrinsics.StackRestore.name
  )

}
