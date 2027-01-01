// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import scala.collection.mutable

import Checks.fail

/** Builds the body of a function. Locals and blocks are created first, so they can be referred to before they are
 *  defined; each instruction then defines its result local. Operands are type-checked as instructions are added. The
 *  instructions of a block follow those of the block started before it.
 *
 *  Debug locations and metadata attachments go to the last instruction added.
 */
private[scalanative] final class FunctionBuilder private[ir] (
    val module: ModuleBuilder,
    val function: GlobalId,
    val fnType: Type.Function,
    ordinal: Int,
    paramNames: Names
) {
  import module.{constants, types}

  private val scratch = module.scratch
  scratch.clear()
  import scratch.{
    blockOrder, debugLocs, insts, locColumn, locInlinedAt, locLine, locScope, locSlot, localNames, localTypes, results
  }

  private var metadataBuilder: MetadataBuilder = null

  /** The function's metadata */
  def metadata: MetadataBuilder = {
    if (metadataBuilder == null)
      metadataBuilder = new MetadataBuilder(module.numbering, module.metadata, MetadataOwner.function(ordinal))
    metadataBuilder
  }

  // The block instructions are added to, -1 if none
  private var currentBlock = -1
  private var currentBlockStart = 0
  private var hasAttachments = false
  private var finished = false

  // The arguments
  locally {
    var i = 0
    while (i < fnType.params.length) {
      val name =
        if (i < paramNames.length) paramNames(i) else Name.None
      define(newLocal(fnType.params(i), name).raw)
      i += 1
    }
  }

  private def define(local: Int): Unit = {
    if (local >= scratch.defined.length)
      scratch.defined = java.util.Arrays.copyOf(scratch.defined, math.max(scratch.defined.length * 2, local + 1))
    scratch.defined(local) = true
  }
  private def isDefined(local: Int): Boolean =
    local < scratch.defined.length && scratch.defined(local)

  def arg(i: Int): Value = {
    if (i >= fnType.params.length) fail(s"no argument $i")
    Value.local(LocalId(i))
  }

  /** A local of type `ty`, to be defined by an instruction. */
  def newLocal(ty: TypeId, name: Name = Name.None): LocalId = {
    if (!types.isFirstClass(ty)) fail(s"a local of type ${types.show(ty)}")
    localTypes += ty.raw
    localNames += name.bits
    LocalId(localTypes.size - 1)
  }

  def localType(id: LocalId): TypeId = TypeId(localTypes(id.raw))

  /** A block, to be started by [[at]]. */
  def newBlock(name: Name = Name.None): BlockId = {
    scratch.blockNames += name.bits
    scratch.blockStarts += -1
    BlockId(scratch.blockNames.size - 1)
  }

  /** Starts adding instructions to `block`, after those of the block before. */
  def startBlock(block: BlockId): Unit = {
    checkOpen()
    checkBlock(block)
    if (scratch.blockStarts(block.raw) >= 0)
      fail(s"block ${block.raw} already started")
    scratch.blockStarts(block.raw) = insts.size
    blockOrder += block.raw
    currentBlock = block.raw
    currentBlockStart = insts.size
  }

  /** The type of an operand. */
  def typeOf(v: Value): TypeId = v.kind match {
    case Value.Kind.Local    => TypeId(localTypes(v.index))
    case Value.Kind.Metadata => types.metadata
    case _                   => module.typeOfConstant(v)
  }

  // Debug locations

  /** Reserves the number of a debug location, to be defined by [[debugLocAt]]: to number it before the scope it refers
   *  to.
   */
  def reserveDebugLoc(): DebugLocId = {
    val i = DebugLocId(locLine.size)
    locLine += -1
    locColumn += -1
    locScope += -1
    locInlinedAt += -1
    locSlot += module.numbering.take()
    i
  }

  /** The debug location, an equal one if defined before. */
  def debugLoc(line: Long, column: Long, scope: MetadataRef, inlinedAt: MetadataRef = MetadataRef.None): DebugLocId =
    debugLocAt(reserveDebugLoc(), line, column, scope, inlinedAt)

  /** The debug location, an equal one if defined before, else the reserved `reserved`, given back otherwise. */
  def debugLocAt(
      reserved: DebugLocId,
      line: Long,
      column: Long,
      scope: MetadataRef,
      inlinedAt: MetadataRef = MetadataRef.None
  ): DebugLocId = {
    if (locScope(reserved.raw) != -1 || reserved.raw != locLine.size - 1)
      fail("reserved location expected")
    if (scope.isNone) fail("a location has a scope")
    scratch.probeLine = line
    scratch.probeColumn = column
    scratch.probeScope = scope.raw
    scratch.probeInlinedAt = inlinedAt.raw
    val h = FunctionScratch.locHash(line, column, scope.raw, inlinedAt.raw)
    val known = scratch.locSet.find(h)
    if (known >= 0) {
      locLine.removeLast()
      locColumn.removeLast()
      locScope.removeLast()
      locInlinedAt.removeLast()
      module.numbering.giveBack(locSlot.removeLast())
      DebugLocId(known)
    } else {
      locLine(reserved.raw) = line
      locColumn(reserved.raw) = column
      locScope(reserved.raw) = scope.raw
      locInlinedAt(reserved.raw) = inlinedAt.raw
      scratch.locSet.add(h, reserved.raw)
      module.numbering.defined(MetadataOrderEntry.Kind.DebugLoc, MetadataOwner.function(ordinal), reserved.raw)
      reserved
    }
  }

  private def checkLast(): Unit =
    if (currentBlock < 0 || insts.size == currentBlockStart)
      fail("no instruction")

  /** Gives the debug location `loc` to the last instruction. */
  def setDebugLoc(loc: DebugLocId): Unit = {
    checkLast()
    if (loc.isNone || loc.raw >= locLine.size || locScope(loc.raw) == -1)
      fail(s"no debug location ${loc.raw}")
    debugLocs(debugLocs.size - 1) = loc.raw
  }

  /** Attaches `node` to the last instruction. */
  def attach(kind: MetadataKind, node: MetadataRef): Unit = {
    checkLast()
    if (kind == MetadataKind.Dbg) fail("see setDebugLoc")
    if (node.isNone) fail("no node to attach")
    val last = insts.size - 1
    if (!hasAttachments) {
      hasAttachments = true
      var i = 0
      while (i < insts.size) { scratch.attachments += -1; i += 1 }
    }
    val pool = scratch.attachmentPool
    val start = scratch.attachments(last)
    if (start == -1) {
      scratch.attachments(last) = pool.size
      pool += 1
    } else {
      // Only the last instruction gets attachments: its own are last
      pool(start) = pool(start) + 1
    }
    pool += kind.id
    pool += node.raw
  }

  // Instructions

  private def add(inst: Inst, result: LocalId, resultType: TypeId): Value = {
    checkOpen()
    if (currentBlock < 0) fail("no block started")
    if (insts.size > currentBlockStart && Inst.isTerminator(insts.last))
      fail("instruction after the terminator of a block")
    // A result not used is not given a local
    if (!result.isNone) {
      if (resultType == types.void) fail("the instruction has no result")
      if (isDefined(result.raw)) fail(s"local ${result.raw} defined twice")
      if (localTypes(result.raw) != resultType.raw)
        fail(s"result of type ${types.show(resultType)} in a local of type ${types.show(localType(result))}")
      define(result.raw)
    }
    insts += inst
    results += result.raw
    debugLocs += DebugLocId.None.raw
    if (hasAttachments) scratch.attachments += -1
    if (result.isNone) Value.None else Value.local(result)
  }

  private def use(v: Value): Unit = {
    if (v.isNone) fail("missing operand")
    v.kind match {
      case Value.Kind.Const =>
        val c = v.index
        var stamps = module.constStamps
        if (c >= stamps.length) {
          stamps = java.util.Arrays.copyOf(stamps, math.max(stamps.length * 2, c + 1))
          module.constStamps = stamps
        }
        if (stamps(c) != ordinal + 1) {
          stamps(c) = ordinal + 1
          scratch.constantsUsed += c
        }
      case Value.Kind.Local =>
        if (v.index >= localTypes.size) fail(s"no local ${v.index}")
      case _ => ()
    }
  }

  /** Bitcode writes a `none` parent pad as the token constant, so it is a constant of the function. */
  private def useNone(): Unit = use(Value.const(FunctionBuilder.noneToken(constants)))

  private def use(vs: Values): Unit = {
    var i = 0
    while (i < vs.length) { use(vs(i)); i += 1 }
  }

  private def expect(v: Value, ty: TypeId, what: String): Unit = {
    val t = typeOf(v)
    if (t != ty) fail(s"$what: ${types.show(t)}, expected ${types.show(ty)}")
  }
  private def expectArg(v: Value, ty: TypeId, i: Int): Unit = {
    val t = typeOf(v)
    if (t != ty)
      fail(s"argument $i: ${types.show(t)}, expected ${types.show(ty)}")
  }
  private def expectPointer(v: Value, what: String): Unit =
    if (!types.isPointer(typeOf(v)))
      fail(s"$what: ${types.show(typeOf(v))} is not a pointer")
  private def checkBlock(b: BlockId): Unit =
    if (b.raw < 0 || b.raw >= scratch.blockNames.size)
      fail(s"no block ${b.raw}")

  def bin(op: BinaryOp, lhs: Value, rhs: Value, result: LocalId, flags: InstFlags = InstFlags.None): Value = {
    use(lhs); use(rhs)
    val t = typeOf(lhs)
    expect(rhs, t, op.name)
    val elem = laneType(t)
    if (op.isFloat) {
      if (!types.isFloatingPoint(elem))
        fail(s"${op.name} of ${types.show(t)}")
    } else if (!types.isInteger(elem)) fail(s"${op.name} of ${types.show(t)}")
    add(Inst.Binary(op, lhs, rhs, flags), result, t)
  }

  def fneg(v: Value, result: LocalId, flags: InstFlags = InstFlags.None): Value = {
    use(v)
    require(types.isFloatingPoint(typeOf(v)))
    add(Inst.FNeg(v, flags), result, typeOf(v))
  }

  /** The type of a lane of a vector, any other type as is. */
  private def laneType(t: TypeId): TypeId =
    if (types.isVector(t)) types.elementType(t, 0)
    else t

  private def haveSameLanes(a: TypeId, b: TypeId): Boolean =
    (types(a), types(b)) match {
      case (Type.VectorOf(n, _, s), Type.VectorOf(m, _, t)) => n == m && s == t
      case (_: Type.VectorOf, _) | (_, _: Type.VectorOf)    => false
      case _                                                => true
    }

  /** The type of a comparison of values of type `t`, `i1` for each lane. */
  private def comparisonType(t: TypeId): TypeId = types(t) match {
    case Type.VectorOf(n, _, scalable) => types.vector(n, types.i1, scalable)
    case _                             => types.i1
  }

  def cast(op: CastOp, v: Value, to: TypeId, result: LocalId, flags: InstFlags = InstFlags.None): Value = {
    use(v)
    val fromType = typeOf(v)
    // Vectors are cast lane by lane, only a bitcast can change their number
    val from = laneType(fromType)
    val toLane = laneType(to)
    def bits(t: TypeId) = types.integerWidth(t)
    val ok = op match {
      case CastOp.Trunc =>
        types.isInteger(from) && types.isInteger(toLane) && bits(from) > bits(toLane)
      case CastOp.ZExt | CastOp.SExt =>
        types.isInteger(from) && types.isInteger(toLane) && bits(from) < bits(toLane)
      case CastOp.FPTrunc | CastOp.FPExt =>
        types.isFloatingPoint(from) && types.isFloatingPoint(toLane) && from != toLane
      case CastOp.FPToUI | CastOp.FPToSI =>
        types.isFloatingPoint(from) && types.isInteger(toLane)
      case CastOp.UIToFP | CastOp.SIToFP =>
        types.isInteger(from) && types.isFloatingPoint(toLane)
      case CastOp.PtrToInt => types.isPointer(from) && types.isInteger(toLane)
      case CastOp.IntToPtr => types.isInteger(from) && types.isPointer(toLane)
      case CastOp.BitCast  =>
        types.isFirstClass(fromType) && types.isFirstClass(to) &&
          !types.isAggregate(fromType) && !types.isAggregate(to)
      case CastOp.AddrSpaceCast => types.isPointer(from) && types.isPointer(toLane)
    }
    if (!ok || (op != CastOp.BitCast && !haveSameLanes(fromType, to)))
      fail(s"${op.name} from ${types.show(fromType)} to ${types.show(to)}")
    add(Inst.Cast(op, v, to, flags), result, to)
  }

  def icmp(pred: IntPredicate, lhs: Value, rhs: Value, result: LocalId, flags: InstFlags = InstFlags.None): Value = {
    use(lhs); use(rhs)
    val t = typeOf(lhs)
    expect(rhs, t, "icmp")
    val lane = laneType(t)
    if (!(types.isInteger(lane) || types.isPointer(lane)))
      fail(s"icmp of ${types.show(t)}")
    add(Inst.ICmp(pred, lhs, rhs, flags), result, comparisonType(t))
  }

  def fcmp(pred: FloatPredicate, lhs: Value, rhs: Value, result: LocalId, flags: InstFlags = InstFlags.None): Value = {
    use(lhs); use(rhs)
    val t = typeOf(lhs)
    expect(rhs, t, "fcmp")
    if (!types.isFloatingPoint(laneType(t))) fail(s"fcmp of ${types.show(t)}")
    add(Inst.FCmp(pred, lhs, rhs, flags), result, comparisonType(t))
  }

  def select(cond: Value, ifTrue: Value, ifFalse: Value, result: LocalId, flags: InstFlags = InstFlags.None): Value = {
    use(cond); use(ifTrue); use(ifFalse)
    expect(cond, types.i1, "select condition")
    val t = typeOf(ifTrue)
    expect(ifFalse, t, "select")
    add(Inst.Select(cond, ifTrue, ifFalse, flags), result, t)
  }

  private def indexedType(agg: TypeId, indices: Array[Int]): TypeId = {
    var t = agg
    var i = 0
    while (i < indices.length) {
      if (!types.isAggregate(t)) fail(s"index into ${types.show(t)}")
      t = types.elementType(t, indices(i))
      i += 1
    }
    t
  }

  def extractValue(agg: Value, indices: Array[Int], result: LocalId): Value = {
    use(agg)
    require(indices.nonEmpty)
    add(Inst.ExtractValue(agg, indices), result, indexedType(typeOf(agg), indices))
  }

  def insertValue(agg: Value, v: Value, indices: Array[Int], result: LocalId): Value = {
    use(agg); use(v)
    require(indices.nonEmpty)
    expect(v, indexedType(typeOf(agg), indices), "insertvalue")
    add(Inst.InsertValue(agg, v, indices), result, typeOf(agg))
  }

  def extractElement(vec: Value, idx: Value, result: LocalId): Value = {
    use(vec); use(idx)
    add(Inst.ExtractElement(vec, idx), result, types.elementType(typeOf(vec), 0))
  }

  def insertElement(vec: Value, v: Value, idx: Value, result: LocalId): Value = {
    use(vec); use(v); use(idx)
    expect(v, types.elementType(typeOf(vec), 0), "insertelement")
    add(Inst.InsertElement(vec, v, idx), result, typeOf(vec))
  }

  def shuffleVector(a: Value, b: Value, mask: Array[Int], result: LocalId): Value = {
    use(a); use(b)
    val t = typeOf(a)
    expect(b, t, "shufflevector")
    val (elem, scalable) = types(t) match {
      case Type.VectorOf(_, e, s) => (e, s)
      case _                      =>
        throw new IllegalArgumentException("shufflevector of non-vectors")
    }
    // Kept as given now: bitcode writes it as a constant of the function, built from it here
    val lanes = mask.clone()
    use(Value.const(FunctionBuilder.shuffleMask(constants, lanes)))
    add(Inst.ShuffleVector(a, b, lanes), result, types.vector(mask.length, elem, scalable))
  }

  def alloca(
      ty: TypeId,
      result: LocalId,
      count: Value = Value.None,
      align: Alignment = Alignment.Unspecified,
      addrSpace: AddressSpace = AddressSpace.Default
  ): Value = {
    require(types.isFirstClass(ty))
    if (!count.isNone) {
      use(count)
      if (!types.isInteger(typeOf(count))) fail("alloca count")
    } else {
      // Bitcode writes the implicit count `i32 1` as a constant of the function
      use(Value.const(FunctionBuilder.oneElement(constants)))
    }
    add(Inst.Alloca(ty, count, align, addrSpace), result, types.ptr(addrSpace))
  }

  def load(
      ty: TypeId,
      ptr: Value,
      result: LocalId,
      align: Alignment = Alignment.Unspecified,
      volatile: Boolean = false,
      ordering: AtomicOrdering = AtomicOrdering.NotAtomic,
      scope: SyncScope = SyncScope.System
  ): Value = {
    use(ptr)
    expectPointer(ptr, "load")
    if (!(types.isFirstClass(ty) && ty != types.metadata))
      fail(s"load of ${types.show(ty)}")
    if (ordering == AtomicOrdering.Release || ordering == AtomicOrdering.AcqRel)
      fail(s"load ${ordering.name}")
    if (!(ordering == AtomicOrdering.NotAtomic || align.isSpecified))
      fail("an atomic load is aligned")
    add(Inst.Load(ty, ptr, align, volatile, ordering, scope), result, ty)
  }

  def store(
      v: Value,
      ptr: Value,
      align: Alignment = Alignment.Unspecified,
      volatile: Boolean = false,
      ordering: AtomicOrdering = AtomicOrdering.NotAtomic,
      scope: SyncScope = SyncScope.System
  ): Unit = {
    use(v); use(ptr)
    expectPointer(ptr, "store")
    if (ordering == AtomicOrdering.Acquire || ordering == AtomicOrdering.AcqRel)
      fail(s"store ${ordering.name}")
    if (!(ordering == AtomicOrdering.NotAtomic || align.isSpecified))
      fail("an atomic store is aligned")
    add(Inst.Store(v, ptr, align, volatile, ordering, scope), LocalId.None, types.void)
  }

  def fence(ordering: AtomicOrdering, scope: SyncScope = SyncScope.System): Unit = {
    ordering match {
      case AtomicOrdering.NotAtomic | AtomicOrdering.Unordered | AtomicOrdering.Monotonic =>
        fail(s"a fence is ${ordering.name}")
      case _ => ()
    }
    add(Inst.Fence(ordering, scope), LocalId.None, types.void)
  }

  def cmpXchg(
      ptr: Value,
      cmp: Value,
      newValue: Value,
      result: LocalId,
      align: Alignment,
      success: AtomicOrdering,
      failure: AtomicOrdering,
      weak: Boolean = false,
      volatile: Boolean = false,
      scope: SyncScope = SyncScope.System
  ): Value = {
    use(ptr); use(cmp); use(newValue)
    expectPointer(ptr, "cmpxchg")
    val t = typeOf(cmp)
    expect(newValue, t, "cmpxchg")
    add(
      Inst.CmpXchg(ptr, cmp, newValue, align, volatile, weak, success, failure, scope),
      result,
      types.struct(t, types.i1)
    )
  }

  def atomicRMW(
      op: AtomicRMWOp,
      ptr: Value,
      v: Value,
      result: LocalId,
      align: Alignment,
      ordering: AtomicOrdering,
      volatile: Boolean = false,
      scope: SyncScope = SyncScope.System
  ): Value = {
    use(ptr); use(v)
    expectPointer(ptr, "atomicrmw")
    add(Inst.AtomicRMW(op, ptr, v, align, volatile, ordering, scope), result, typeOf(v))
  }

  /** `getelementptr`; the array of indices is not copied. */
  def gep(source: TypeId, base: Value, indices: Values, result: LocalId, flags: InstFlags = InstFlags.None): Value = {
    use(base); use(indices)
    expectPointer(base, "getelementptr")
    var t = source
    var i = 0
    while (i < indices.length) {
      val idx = indices(i)
      if (!types.isInteger(typeOf(idx))) fail("getelementptr index")
      if (i > 0) {
        t = types(t) match {
          case _: Type.Struct | _: Type.Named =>
            if (!idx.isConst) fail("a struct is indexed by a constant")
            constants(idx.const) match {
              case Constant.Int(_, n) => types.elementType(t, n)
              case other              =>
                throw new IllegalArgumentException(s"struct index $other")
            }
          case _ => types.elementType(t, 0)
        }
      }
      i += 1
    }
    add(Inst.GetElementPtr(source, base, indices, flags), result, typeOf(base))
  }

  /** `phi`; the arrays are not copied. Incoming values may be defined later. */
  def phi(ty: TypeId, values: Values, from: BlockIds, result: LocalId, flags: InstFlags = InstFlags.None): Value = {
    use(values)
    if (values.length != from.length) fail("a value per predecessor")
    var k = currentBlockStart
    while (k < insts.size) {
      if (!insts(k).isInstanceOf[Inst.Phi]) fail("phis come first in a block")
      k += 1
    }
    var i = 0
    while (i < values.length) {
      expect(values(i), ty, "phi")
      checkBlock(from(i))
      i += 1
    }
    add(Inst.Phi(ty, values, from, flags), result, ty)
  }

  private def checkCall(fnTy: TypeId, callee: Value, args: Values): Type.Function = {
    use(callee); use(args)
    val f = types.functionType(fnTy)
    if (!types.isPointer(typeOf(callee))) fail("callee is not a pointer")
    if (f.varargs) {
      if (args.length < f.params.length) fail("too few arguments")
    } else if (args.length != f.params.length)
      fail(s"${args.length} arguments, expected ${f.params.length}")
    var i = 0
    while (i < f.params.length) {
      expectArg(args(i), f.params(i), i)
      i += 1
    }
    f
  }

  /** `call`; the array of arguments is not copied. */
  /** A call of the function `callee`, of its declared type. */
  def call(callee: GlobalId, args: Values): Value = call(callee, args, LocalId.None)
  def call(callee: GlobalId, args: Values, result: LocalId): Value =
    call(module.global(callee).valueType, Value.global(callee), args, result)

  def call(
      fnTy: TypeId,
      callee: Value,
      args: Values,
      result: LocalId = LocalId.None,
      attrs: AttributeListId = AttributeListId.Empty,
      callingConv: CallingConv = CallingConv.C,
      tail: TailCallKind = TailCallKind.None,
      flags: InstFlags = InstFlags.None
  ): Value = {
    val f = checkCall(fnTy, callee, args)
    add(Inst.Call(fnTy, callee, args, callingConv, attrs, tail, flags), result, f.ret)
  }

  def invoke(
      fnTy: TypeId,
      callee: Value,
      args: Values,
      normal: BlockId,
      unwind: BlockId,
      result: LocalId = LocalId.None,
      attrs: AttributeListId = AttributeListId.Empty,
      callingConv: CallingConv = CallingConv.C
  ): Value = {
    val f = checkCall(fnTy, callee, args)
    checkBlock(normal); checkBlock(unwind)
    add(Inst.Invoke(fnTy, callee, args, callingConv, attrs, normal, unwind), result, f.ret)
  }

  def landingPad(ty: TypeId, cleanup: Boolean, clauses: Values, filters: Array[Boolean], result: LocalId): Value = {
    use(clauses)
    require(filters.length == clauses.length)
    if (!(cleanup || clauses.length > 0))
      fail("a landingpad without clauses is a cleanup")
    add(Inst.LandingPad(ty, cleanup, clauses, filters), result, ty)
  }

  def catchSwitch(parent: Value, handlers: BlockIds, unwind: BlockId, result: LocalId): Value = {
    if (!parent.isNone) {
      use(parent); expect(parent, types.token, "catchswitch parent")
    } else useNone()
    var i = 0
    while (i < handlers.length) { checkBlock(handlers(i)); i += 1 }
    if (!unwind.isNone) checkBlock(unwind)
    add(Inst.CatchSwitch(parent, handlers, unwind), result, types.token)
  }

  def catchPad(catchSwitch: Value, args: Values, result: LocalId): Value = {
    use(catchSwitch); use(args)
    expect(catchSwitch, types.token, "catchpad")
    add(Inst.CatchPad(catchSwitch, args), result, types.token)
  }

  def cleanupPad(parent: Value, args: Values, result: LocalId): Value = {
    if (!parent.isNone) use(parent) else useNone()
    use(args)
    add(Inst.CleanupPad(parent, args), result, types.token)
  }

  def catchRet(pad: Value, to: BlockId): Unit = {
    use(pad); checkBlock(to)
    expect(pad, types.token, "catchret")
    add(Inst.CatchRet(pad, to), LocalId.None, types.void)
  }

  def cleanupRet(pad: Value, unwind: BlockId = BlockId.None): Unit = {
    use(pad)
    if (!unwind.isNone) checkBlock(unwind)
    add(Inst.CleanupRet(pad, unwind), LocalId.None, types.void)
  }

  def resume(v: Value): Unit = {
    use(v)
    add(Inst.Resume(v), LocalId.None, types.void)
  }

  def vaArg(list: Value, ty: TypeId, result: LocalId): Value = {
    use(list)
    expectPointer(list, "va_arg")
    add(Inst.VAArg(list, ty), result, ty)
  }

  def freeze(v: Value, result: LocalId): Value = {
    use(v)
    add(Inst.Freeze(v), result, typeOf(v))
  }

  def ret(v: Value): Unit = {
    if (v.isNone) {
      if (fnType.ret != types.void)
        fail("ret void from a function returning a value")
    } else {
      use(v)
      expect(v, fnType.ret, "ret")
    }
    add(Inst.Ret(v), LocalId.None, types.void)
  }
  def retVoid(): Unit = ret(Value.None)

  def br(to: BlockId): Unit = {
    checkBlock(to)
    add(Inst.Branch(to), LocalId.None, types.void)
  }

  def condBr(cond: Value, ifTrue: BlockId, ifFalse: BlockId): Unit = {
    use(cond)
    expect(cond, types.i1, "br condition")
    checkBlock(ifTrue); checkBlock(ifFalse)
    add(Inst.CondBranch(cond, ifTrue, ifFalse), LocalId.None, types.void)
  }

  /** `switch`; the arrays are not copied. */
  def switch(cond: Value, default: BlockId, cases: Values, targets: BlockIds): Unit = {
    use(cond); use(cases)
    val t = typeOf(cond)
    if (!types.isInteger(t)) fail("switch on a non-integer")
    require(cases.length == targets.length)
    checkBlock(default)
    var i = 0
    while (i < cases.length) {
      if (!cases(i).isConst) fail("a case is a constant")
      expect(cases(i), t, "case")
      checkBlock(targets(i))
      i += 1
    }
    add(Inst.Switch(cond, default, cases, targets), LocalId.None, types.void)
  }

  def unreachable(): Unit = add(Inst.Unreachable, LocalId.None, types.void)

  /** Ends the body; `subprogram` is the function's `!dbg`. */
  def finish(subprogram: MetadataRef = MetadataRef.None): FunctionBody = {
    checkOpen()
    if (blockOrder.size == 0) fail("a function body has blocks")
    val nBlocks = scratch.blockNames.size
    val blocks = new Array[Block](nBlocks)
    var l = 0
    while (l < blockOrder.size) {
      val b = blockOrder(l)
      val start = scratch.blockStarts(b)
      val end =
        if (l + 1 < blockOrder.size) scratch.blockStarts(blockOrder(l + 1))
        else insts.size
      if (end == start || !Inst.isTerminator(insts(end - 1)))
        fail(s"block ${module.names.show(new Name(scratch.blockNames(b)))} has no terminator")
      blocks(b) = new Block(new Name(scratch.blockNames(b)), start, end)
      l += 1
    }
    var i = 0
    while (i < nBlocks) {
      if (blocks(i) == null)
        fail(s"block $i (${module.names.show(new Name(scratch.blockNames(i)))}) is never started")
      i += 1
    }
    i = fnType.params.length
    while (i < localTypes.size) {
      if (!isDefined(i))
        fail(s"local ${module.names.show(new Name(localNames(i)))} is never defined")
      i += 1
    }
    finished = true
    val body = new FunctionBody(
      ordinal,
      fnType.params.length,
      blocks,
      blockOrder.toArray,
      insts.toArray,
      results.toArray,
      debugLocs.toArray,
      if (hasAttachments) scratch.attachments.toArray else null,
      localTypes.toArray,
      localNames.toArray,
      locLine.toArray,
      locColumn.toArray,
      locScope.toArray,
      locInlinedAt.toArray,
      locSlot.toArray,
      scratch.attachmentPool.toArray,
      if (metadataBuilder == null) MetadataPartition.empty
      else metadataBuilder.freeze(),
      scratch.constantsUsed.toArray
    )
    module.finishBody(function, body, subprogram)
    body
  }

  private def checkOpen(): Unit = if (finished) fail("the function is finished")
}

private[scalanative] object FunctionBuilder {

  /** The count of an `alloca` of one element, `i32 1`. */
  def oneElement(constants: ConstTable): ConstId = constants.int(constants.types.i32, 1)

  /** The parent pad `none`, the token none. */
  def noneToken(constants: ConstTable): ConstId = constants.zero(constants.types.token)

  /** The mask of a `shufflevector` as the constant bitcode writes, a vector of `i32`, poison where
   *  [[Inst.ShuffleVector.PoisonElement]].
   */
  def shuffleMask(constants: ConstTable, mask: Array[Int]): ConstId = {
    val types = constants.types
    val elems = new Array[Int](mask.length)
    var i = 0
    while (i < mask.length) {
      val c =
        if (mask(i) == Inst.ShuffleVector.PoisonElement) constants.poison(types.i32)
        else constants.int(types.i32, mask(i))
      elems(i) = Value.const(c).bits
      i += 1
    }
    constants.aggregate(types.vector(mask.length, types.i32), new Values(elems))
  }
}
