// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

/** The block ids, record codes and encodings of LLVM bitcode, as `LLVMBitCodes.h` and `BitCodeEnums.h` define them, one
 *  object per block. Record codes are never reused: those of the oldest supported reader are valid for every newer one.
 *
 *  Refer to them qualified, e.g. `BitcodeCodes.Type.Integer`. No type ascriptions: they are constants, inlined.
 */
private[ir] object BitcodeCodes {

  type Record = Int

  type Block = Int

  object Block {
    final val BlockInfo = 0
    final val Module = 8
    final val ParamAttr = 9
    final val ParamAttrGroup = 10
    final val Constants = 11
    final val Function = 12
    final val Identification = 13
    final val ValueSymtab = 14
    final val Metadata = 15
    final val MetadataAttachment = 16
    final val Type = 17
    final val MetadataKind = 22
    final val Strtab = 23
    final val SyncScopeNames = 26
  }

  /** The id of an abbreviation in a block: a fixed one or one defined, from [[Abbrev.FirstApplication]] */
  type Abbrev = Int

  /** Abbreviation ids fixed in every block */
  object Abbrev {
    final val EndBlock = 0
    final val EnterSubblock = 1
    final val DefineAbbrev = 2
    final val UnabbrevRecord = 3
    final val FirstApplication = 4
  }

  object BlockInfo {
    final val SetBid = 1
  }

  object Identification {
    final val String = 1
    final val Epoch = 2
    final val CurrentEpoch = 0
  }

  object Module {
    final val Version = 1
    final val Triple = 2
    final val SectionName = 5
    final val GlobalVar = 7
    final val Function = 8
    final val Comdat = 12
    final val VSTOffset = 13
    final val Alias = 14
  }

  /** PARAMATTR_BLOCK and PARAMATTR_GROUP_BLOCK */
  object ParamAttr {
    final val Entry = 2
    final val GroupEntry = 3

    // The kind of each attribute in a group entry
    final val Enum = 0
    final val Int = 1
    final val String = 3
    final val StringWithValue = 4
    final val Type = 6

    /** The index of the function attributes of a group: `AttributeList::FunctionIndex`, ~0U */
    final val FunctionIndex = 0xffffffffL
  }

  /** TYPE_BLOCK_NEW */
  object Type {
    final val NumEntry = 1
    final val Void = 2
    final val Float = 3
    final val Double = 4
    final val Label = 5
    final val Opaque = 6
    final val Integer = 7
    final val Half = 10
    final val Array = 11
    final val Vector = 12
    final val Metadata = 16
    final val StructAnon = 18
    final val StructName = 19
    final val StructNamed = 20
    final val Function = 21
    final val Token = 22
    final val BFloat = 23
    final val OpaquePointer = 25
  }

  object ValueSymtab {
    final val FunctionEntry = 3
  }

  /** METADATA_BLOCK, METADATA_KIND_BLOCK and METADATA_ATTACHMENT */
  object Metadata {
    final val Value = 2
    final val Node = 3
    final val Name = 4
    final val DistinctNode = 5
    final val Kind = 6
    final val Location = 7
    final val NamedNode = 10
    final val Attachment = 11
    final val Subrange = 13
    final val BasicType = 15
    final val File = 16
    final val DerivedType = 17
    final val CompositeType = 18
    final val SubroutineType = 19
    final val CompileUnit = 20
    final val Subprogram = 21
    final val LexicalBlock = 22
    final val LocalVar = 28
    final val Expression = 29
    final val Strings = 35
  }

  /** CONSTANTS_BLOCK */
  object Constant {
    final val SetType = 1
    final val Null = 2
    final val Undef = 3
    final val Integer = 4
    final val WideInteger = 5
    final val Float = 6
    final val Aggregate = 7
    final val String = 8
    final val CString = 9
    final val ExprBinop = 10
    final val ExprCast = 11

    /** `getelementptr` without flags, with the source element type: `CST_CODE_CE_GEP_OLD` since LLVM 19 */
    final val ExprGEPNoFlags = 12
    final val ExprInboundsGEP = 20
    final val Poison = 26
    final val InlineAsm = 30
  }

  /** FUNCTION_BLOCK */
  object Function {
    final val DeclareBlocks = 1
    final val Binop = 2
    final val Cast = 3
    final val ExtractElement = 6
    final val InsertElement = 7
    final val ShuffleVector = 8
    final val Ret = 10
    final val Br = 11
    final val Switch = 12
    final val Invoke = 13
    final val Unreachable = 15
    final val Phi = 16
    final val Alloca = 19
    final val Load = 20
    final val VAArg = 23
    final val ExtractValue = 26
    final val InsertValue = 27
    final val Cmp2 = 28
    final val VSelect = 29
    final val DebugLocAgain = 33
    final val Call = 34
    final val DebugLoc = 35
    final val Fence = 36
    final val Resume = 39
    final val LoadAtomic = 41
    final val GEP = 43
    final val Store = 44
    final val StoreAtomic = 45
    final val CmpXchg = 46
    final val LandingPad = 47
    final val CleanupRet = 48
    final val CatchRet = 49
    final val CatchPad = 50
    final val CleanupPad = 51
    final val CatchSwitch = 52
    final val Unop = 56
    final val Freeze = 58
    final val AtomicRMW = 59
  }

  /** SYNC_SCOPE_NAMES_BLOCK, and the ids of the scopes in the one written */
  object SyncScope {
    final val Name = 1
    final val SingleThread = 0
    final val System = 1
  }

  object Strtab {
    final val Blob = 1
  }

  /** The flags of an instruction or a constant expression, as bitcode encodes them */
  type Flags = Int

  /** Each family of operators numbers its flags from bit 0 */
  object Flags {
    // add, sub, mul, shl, trunc
    final val NoUnsignedWrap = 1 << 0
    final val NoSignedWrap = 1 << 1
    // udiv, sdiv, lshr, ashr
    final val Exact = 1 << 0
    // or
    final val Disjoint = 1 << 0
    // zext, uitofp
    final val NonNeg = 1 << 0
    // icmp
    final val SameSign = 1 << 0
    // getelementptr
    final val GEPInbounds = 1 << 0
    final val GEPNoUnsignedSignedWrap = 1 << 1
    final val GEPNoUnsignedWrap = 1 << 2
    // Fast-math, of floating point operations, calls, phi and select
    final val NoNaNs = 1 << 1
    final val NoInfs = 1 << 2
    final val NoSignedZeros = 1 << 3
    final val AllowReciprocal = 1 << 4
    final val AllowContract = 1 << 5
    final val ApproxFunc = 1 << 6
    final val AllowReassoc = 1 << 7
  }

  /** Bit positions in the calling-convention field of call and invoke records */
  object Call {
    final val Tail = 0
    final val CallingConv = 1
    final val MustTail = 14
    final val ExplicitType = 15
    final val NoTail = 16
    final val FastMath = 17
    final val InvokeExplicitType = 13
  }

  /** The packed field of an alloca (AllocaPackedValues) */
  object Alloca {
    final val AlignLowerBits = 5
    final val ExplicitType = 1 << 6
    final val AlignUpperShift = 8
  }

  /** The kinds of landingpad clauses */
  object LandingPad {
    final val Catch = 0
    final val Filter = 1
  }
}
