// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

/** The block ids, record codes and encodings of LLVM bitcode, one object per enum of `LLVMBitCodes.h` and
 *  `BitCodeEnums.h` of LLVM 23, and the encodings `BitcodeWriter.cpp` gives to the enums of the IR.
 *
 *  Every number of an enum is listed, in order:
 *    - a code without a version is read by LLVM 15, the oldest reader supported; `// LLVM N+` marks one that older
 *      readers reject;
 *    - a deprecated code, still read but no longer written, is a comment, as is a number LLVM never used or retired.
 *
 *  Codes are never reused, so a code is read alike by every release that knows it. The enums of the module summary
 *  (ThinLTO) are left out. Refer to the codes qualified, e.g. `BitcodeCodes.Type.Integer`. No type ascriptions: they
 *  are constants, inlined.
 */
private[ir] object BitcodeCodes {

  /** The first word of a bitcode file, little-endian: 'B', 'C', 0xC0DE */
  final val Magic = 0xdec04342L

  type Record = Int

  type Block = Int

  /** `BlockIDs` and `StandardBlockIDs` */
  object Block {
    final val BlockInfo = 0
    // 1 to 7: reserved for the standard blocks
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
    final val UseList = 18
    final val ModuleStrtab = 19
    final val GlobalValueSummary = 20
    final val OperandBundleTags = 21
    final val MetadataKind = 22
    final val Strtab = 23
    final val FullLTOGlobalValueSummary = 24
    final val Symtab = 25
    final val SyncScopeNames = 26
  }

  /** The id of an abbreviation in a block: a fixed one or one defined, from [[Abbrev.FirstApplication]] */
  type Abbrev = Int

  /** `FixedAbbrevIDs`: abbreviation ids fixed in every block */
  object Abbrev {
    final val EndBlock = 0
    final val EnterSubblock = 1
    final val DefineAbbrev = 2
    final val UnabbrevRecord = 3
    final val FirstApplication = 4
  }

  /** The widths, in bits, the bitstream fixes: `StandardWidths` and those of `BitstreamWriter.h` */
  object Width {
    // The header of a block: its id, the width of its abbreviation ids, its size in words
    final val BlockId = 8
    final val CodeLength = 4
    final val BlockSize = 32

    /** The width of the abbreviation ids of BLOCKINFO, as LLVM writes it */
    final val BlockInfoCodeLength = 2

    /** Each field of an unabbreviated record, VBR: its code, its number of operands and each operand */
    final val UnabbrevField = 6

    // The definition of an abbreviation: its number of operands, VBR, then each operand: a literal flag and its value,
    // VBR, or its encoding and, for a fixed or VBR one, its width, VBR
    final val AbbrevOperandCount = 5
    final val AbbrevIsLiteral = 1
    final val AbbrevLiteral = 8
    final val AbbrevEncoding = 3
    final val AbbrevEncodingData = 5

    // In an abbreviated record, VBR: the length of an array or a blob
    final val ArrayLength = 6
    final val BlobLength = 6
    final val Char6 = 6
  }

  /** `BlockInfoCodes` */
  object BlockInfo {
    final val SetBid = 1
    final val BlockName = 2
    final val SetRecordName = 3
  }

  /** `IdentificationCodes` */
  object Identification {
    final val String = 1
    final val Epoch = 2

    /** The epoch written: `bitc::BITCODE_CURRENT_EPOCH`, unchanged since LLVM 4 */
    final val CurrentEpoch = 0
  }

  /** `ModuleCodes` */
  object Module {
    final val Version = 1
    final val Triple = 2
    final val DataLayout = 3
    final val Asm = 4
    final val SectionName = 5
    // 6: MODULE_CODE_DEPLIB, deprecated
    final val GlobalVar = 7
    final val Function = 8
    // 9: MODULE_CODE_ALIAS_OLD, deprecated
    // 10: unused
    final val GCName = 11
    final val Comdat = 12
    final val VSTOffset = 13
    final val Alias = 14
    // 15: MODULE_CODE_METADATA_VALUES_UNUSED, deprecated
    final val SourceFilename = 16
    final val Hash = 17
    final val IFunc = 18
    final val AsmProperty = 19 // LLVM 23+
    final val GUIDList = 20 // LLVM 23+

    /** The version of `Version`'s record: operands relative to the instruction */
    final val CurrentVersion = 2
  }

  /** `AttributeCodes`, of PARAMATTR_BLOCK and PARAMATTR_GROUP_BLOCK, and how a group entry encodes its attributes */
  object ParamAttr {
    // 1: PARAMATTR_CODE_ENTRY_OLD, deprecated
    final val Entry = 2
    final val GroupEntry = 3

    // The kind of each attribute in a group entry
    final val Enum = 0
    final val Int = 1
    // 2: unused
    final val String = 3
    final val StringWithValue = 4
    // 5: a type attribute without its type
    final val Type = 6
    // 7: a constant range, LLVM 19+
    // 8: a list of constant ranges, LLVM 19+

    // The index of a group: what its attributes apply to
    /** The function: `AttributeList::FunctionIndex`, ~0U */
    final val FunctionIndex = 0xffffffffL
    final val ReturnIndex = 0

    /** Parameter `i` is at `FirstParameterIndex + i` */
    final val FirstParameterIndex = 1
  }

  /** The packed field of a global variable record */
  object GlobalVar {
    final val IsConstant = 1 << 0
    final val ExplicitType = 1 << 1
    final val AddressSpaceShift = 2
  }

  /** The flags field of an inline asm constant */
  object InlineAsm {
    final val SideEffect = 1 << 0
    final val AlignStack = 1 << 1
    final val IntelDialect = 1 << 2
    final val CanThrow = 1 << 3
  }

  /** `TypeCodes`, of TYPE_BLOCK_NEW */
  object Type {
    final val NumEntry = 1
    final val Void = 2
    final val Float = 3
    final val Double = 4
    final val Label = 5
    final val Opaque = 6
    final val Integer = 7
    // 8: TYPE_CODE_POINTER, deprecated, typed pointers, gone since LLVM 17
    // 9: TYPE_CODE_FUNCTION_OLD, deprecated
    final val Half = 10
    final val Array = 11
    final val Vector = 12
    final val X86FP80 = 13
    final val FP128 = 14
    final val PPCFP128 = 15
    final val Metadata = 16
    final val X86MMX = 17
    final val StructAnon = 18
    final val StructName = 19
    final val StructNamed = 20
    final val Function = 21
    final val Token = 22
    final val BFloat = 23
    final val X86AMX = 24
    final val OpaquePointer = 25
    final val TargetType = 26 // LLVM 16+
    final val Byte = 27 // LLVM 23+
  }

  /** `OperandBundleTagCode` */
  object OperandBundleTag {
    final val Tag = 1
  }

  /** `SyncScopeNameCode`, and the ids of the scopes in the block written */
  object SyncScope {
    final val Name = 1
    final val SingleThread = 0
    final val System = 1
  }

  /** `ValueSymtabCodes` */
  object ValueSymtab {
    final val Entry = 1
    final val BBEntry = 2
    final val FunctionEntry = 3
    // 4: unused
    final val CombinedEntry = 5
  }

  /** `MetadataCodes`, of METADATA_BLOCK, METADATA_KIND_BLOCK and METADATA_ATTACHMENT */
  object Metadata {
    // 1: METADATA_STRING_OLD, deprecated
    final val Value = 2
    final val Node = 3
    final val Name = 4
    final val DistinctNode = 5
    final val Kind = 6
    final val Location = 7
    // 8: METADATA_OLD_NODE, deprecated
    // 9: METADATA_OLD_FN_NODE, deprecated
    final val NamedNode = 10
    final val Attachment = 11
    final val GenericDebug = 12
    final val Subrange = 13
    final val Enumerator = 14
    final val BasicType = 15
    final val File = 16
    final val DerivedType = 17
    final val CompositeType = 18
    final val SubroutineType = 19
    final val CompileUnit = 20
    final val Subprogram = 21
    final val LexicalBlock = 22
    final val LexicalBlockFile = 23
    final val Namespace = 24
    final val TemplateType = 25
    final val TemplateValue = 26
    final val GlobalVar = 27
    final val LocalVar = 28
    final val Expression = 29
    final val ObjCProperty = 30
    final val ImportedEntity = 31
    final val Module = 32
    final val Macro = 33
    final val MacroFile = 34
    final val Strings = 35
    final val GlobalDeclAttachment = 36
    final val GlobalVarExpr = 37
    final val IndexOffset = 38
    final val Index = 39
    final val Label = 40
    final val StringType = 41
    // 42: unused
    // 43: unused
    final val CommonBlock = 44
    final val GenericSubrange = 45
    final val ArgList = 46
    final val AssignId = 47 // LLVM 16+
    final val SubrangeType = 48 // LLVM 21+
    final val FixedPointType = 49 // LLVM 21+
  }

  /** The first field of a debug info record: bit 0 is `distinct`, the others depend on the record */
  object MetadataFlags {
    final val Distinct = 1 << 0
    // DISubprogram
    final val HasUnit = 1 << 1
    final val HasSPFlags = 1 << 2
    // DILocalVariable
    final val HasAlignment = 1 << 1
    // DICompositeType, DISubroutineType
    final val NotUsedInOldTypeRef = 1 << 1
  }

  /** `ConstantsCodes`, of CONSTANTS_BLOCK */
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

    /** CST_CODE_CE_GEP_OLD: without flags, with the source element type: `CST_CODE_CE_GEP` before LLVM 19 */
    final val ExprGEPNoFlags = 12
    final val ExprSelect = 13
    final val ExprExtractElement = 14
    final val ExprInsertElement = 15
    final val ExprShuffleVector = 16
    final val ExprCmp = 17
    // 18: CST_CODE_INLINEASM_OLD, deprecated
    final val ExprShuffleVectorEx = 19
    final val ExprInboundsGEP = 20
    final val BlockAddress = 21
    final val Data = 22
    // 23: CST_CODE_INLINEASM_OLD2, deprecated
    // 24: CST_CODE_CE_GEP_WITH_INRANGE_INDEX_OLD, deprecated
    final val ExprUnop = 25
    final val Poison = 26
    final val DSOLocalEquivalent = 27
    // 28: CST_CODE_INLINEASM_OLD3, deprecated
    final val NoCFIValue = 29
    final val InlineAsm = 30
    final val ExprGEPWithInRange = 31 // LLVM 19+
    /** CST_CODE_CE_GEP: with the flags of LLVM 19 */
    final val ExprGEP = 32 // LLVM 19+
    final val PtrAuth = 33 // LLVM 19+
    final val PtrAuth2 = 34 // LLVM 22+
    final val Byte = 35 // LLVM 23+
    final val WideByte = 36 // LLVM 23+
  }

  /** `CastOpcodes` */
  object Cast {
    final val Trunc = 0
    final val ZExt = 1
    final val SExt = 2
    final val FPToUI = 3
    final val FPToSI = 4
    final val UIToFP = 5
    final val SIToFP = 6
    final val FPTrunc = 7
    final val FPExt = 8
    final val PtrToInt = 9
    final val IntToPtr = 10
    final val BitCast = 11
    final val AddrSpaceCast = 12
    final val PtrToAddr = 13 // LLVM 22+
  }

  /** `UnaryOpcodes` */
  object Unop {
    final val FNeg = 0
  }

  /** `BinaryOpcodes`. Floating point operations share them: `fadd` is `Add`, `fsub` `Sub`, `fmul` `Mul`, `fdiv` `SDiv`
   *  and `frem` `SRem`.
   */
  object Binop {
    final val Add = 0
    final val Sub = 1
    final val Mul = 2
    final val UDiv = 3
    final val SDiv = 4
    final val URem = 5
    final val SRem = 6
    final val Shl = 7
    final val LShr = 8
    final val AShr = 9
    final val And = 10
    final val Or = 11
    final val Xor = 12
  }

  /** `RMWOperations` */
  object AtomicRMW {
    final val Xchg = 0
    final val Add = 1
    final val Sub = 2
    final val And = 3
    final val Nand = 4
    final val Or = 5
    final val Xor = 6
    final val Max = 7
    final val Min = 8
    final val UMax = 9
    final val UMin = 10
    final val FAdd = 11
    final val FSub = 12
    final val FMax = 13
    final val FMin = 14
    final val UIncWrap = 15 // LLVM 16+
    final val UDecWrap = 16 // LLVM 16+
    final val USubCond = 17 // LLVM 20+
    final val USubSat = 18 // LLVM 20+
    final val FMaximum = 19 // LLVM 21+
    final val FMinimum = 20 // LLVM 21+
    final val FMaximumNum = 21 // LLVM 23+
    final val FMinimumNum = 22 // LLVM 23+
  }

  /** `AtomicOrderingCodes` */
  object AtomicOrdering {
    final val NotAtomic = 0
    final val Unordered = 1
    final val Monotonic = 2
    final val Acquire = 3
    final val Release = 4
    final val AcqRel = 5
    final val SeqCst = 6
  }

  /** `FunctionCodes`, of FUNCTION_BLOCK */
  object Function {
    final val DeclareBlocks = 1
    final val Binop = 2
    final val Cast = 3
    // 4: FUNC_CODE_INST_GEP_OLD, deprecated
    final val Select = 5
    final val ExtractElement = 6
    final val InsertElement = 7
    final val ShuffleVector = 8
    final val Cmp = 9
    final val Ret = 10
    final val Br = 11
    final val Switch = 12
    final val Invoke = 13
    // 14: unused
    final val Unreachable = 15
    final val Phi = 16
    // 17: unused
    // 18: unused
    final val Alloca = 19
    final val Load = 20
    // 21: unused
    // 22: unused
    final val VAArg = 23
    // 24: FUNC_CODE_INST_STORE_OLD, deprecated
    // 25: unused
    final val ExtractValue = 26
    final val InsertValue = 27
    final val Cmp2 = 28
    final val VSelect = 29
    // 30: FUNC_CODE_INST_INBOUNDS_GEP_OLD, deprecated
    final val IndirectBr = 31
    // 32: unused
    final val DebugLocAgain = 33
    final val Call = 34
    final val DebugLoc = 35
    final val Fence = 36
    // 37: FUNC_CODE_INST_CMPXCHG_OLD, deprecated
    // 38: FUNC_CODE_INST_ATOMICRMW_OLD, deprecated
    final val Resume = 39
    // 40: FUNC_CODE_INST_LANDINGPAD_OLD, deprecated
    final val LoadAtomic = 41
    // 42: FUNC_CODE_INST_STOREATOMIC_OLD, deprecated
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
    // 53: unused
    // 54: unused
    final val OperandBundle = 55
    final val Unop = 56
    final val CallBr = 57
    final val Freeze = 58
    final val AtomicRMW = 59
    final val BlockAddrUsers = 60
    final val DebugRecordValue = 61 // LLVM 19+
    final val DebugRecordDeclare = 62 // LLVM 19+
    final val DebugRecordAssign = 63 // LLVM 19+
    final val DebugRecordValueSimple = 64 // LLVM 19+
    final val DebugRecordLabel = 65 // LLVM 19+
    final val DebugRecordDeclareValue = 66 // LLVM 22+
  }

  /** `UseListCodes` */
  object UseList {
    final val Default = 1
    final val BB = 2
  }

  /** `AttributeKindCodes` */
  object AttributeKind {
    final val Align = 1
    final val AlwaysInline = 2
    final val ByVal = 3
    final val InlineHint = 4
    final val InReg = 5
    final val MinSize = 6
    final val Naked = 7
    final val Nest = 8
    final val NoAlias = 9
    final val NoBuiltin = 10
    final val NoCapture = 11
    final val NoDuplicate = 12
    final val NoImplicitFloat = 13
    final val NoInline = 14
    final val NonLazyBind = 15
    final val NoRedZone = 16
    final val NoReturn = 17
    final val NoUnwind = 18
    final val OptimizeForSize = 19
    final val ReadNone = 20
    final val ReadOnly = 21
    final val Returned = 22
    final val ReturnsTwice = 23
    final val SExt = 24
    final val StackAlignment = 25
    final val StackProtect = 26
    final val StackProtectReq = 27
    final val StackProtectStrong = 28
    final val StructRet = 29
    final val SanitizeAddress = 30
    final val SanitizeThread = 31
    final val SanitizeMemory = 32
    final val UWTable = 33
    final val ZExt = 34
    final val Builtin = 35
    final val Cold = 36
    final val OptimizeNone = 37
    final val InAlloca = 38
    final val NonNull = 39
    final val JumpTable = 40
    final val Dereferenceable = 41
    final val DereferenceableOrNull = 42
    final val Convergent = 43
    final val SafeStack = 44
    final val ArgMemOnly = 45
    final val SwiftSelf = 46
    final val SwiftError = 47
    final val NoRecurse = 48
    final val InaccessibleMemOnly = 49
    final val InaccessibleMemOrArgMemOnly = 50
    final val AllocSize = 51
    final val WriteOnly = 52
    final val Speculatable = 53
    final val StrictFP = 54
    final val SanitizeHWAddress = 55
    final val NoCfCheck = 56
    final val OptForFuzzing = 57
    final val ShadowCallStack = 58
    final val SpeculativeLoadHardening = 59
    final val ImmArg = 60
    final val WillReturn = 61
    final val NoFree = 62
    final val NoSync = 63
    final val SanitizeMemTag = 64
    final val Preallocated = 65
    final val NoMerge = 66
    final val NullPointerIsValid = 67
    final val NoUndef = 68
    final val ByRef = 69
    final val MustProgress = 70
    final val NoCallback = 71
    final val Hot = 72
    final val NoProfile = 73
    final val VScaleRange = 74
    final val SwiftAsync = 75
    final val NoSanitizeCoverage = 76
    final val ElementType = 77
    final val DisableSanitizerInstrumentation = 78
    final val NoSanitizeBounds = 79
    final val AllocAlign = 80
    final val AllocatedPointer = 81
    final val AllocKind = 82
    final val PreSplitCoroutine = 83
    final val FnRetThunkExtern = 84
    final val SkipProfile = 85 // LLVM 16+
    final val Memory = 86 // LLVM 16+
    final val NoFPClass = 87 // LLVM 17+
    final val OptimizeForDebugging = 88 // LLVM 18+
    final val Writable = 89 // LLVM 18+
    final val CoroOnlyDestroyWhenComplete = 90 // LLVM 18+
    final val DeadOnUnwind = 91 // LLVM 18+
    final val Range = 92 // LLVM 19+
    final val SanitizeNumericalStability = 93 // LLVM 19+
    final val Initializes = 94 // LLVM 19+
    final val HybridPatchable = 95 // LLVM 19+
    final val SanitizeRealtime = 96 // LLVM 20+
    final val SanitizeRealtimeBlocking = 97 // LLVM 20+
    final val CoroElideSafe = 98 // LLVM 20+
    final val NoExt = 99 // LLVM 20+
    final val NoDivergenceSource = 100 // LLVM 20+
    final val SanitizeType = 101 // LLVM 20+
    final val Captures = 102 // LLVM 20+
    final val DeadOnReturn = 103 // LLVM 21+
    final val SanitizeAllocToken = 104 // LLVM 22+
    final val NoCreateUndefOrPoison = 105 // LLVM 22+
    final val DenormalFPEnv = 106 // LLVM 23+
    final val NoOutline = 107 // LLVM 23+
    final val Flatten = 108 // LLVM 23+
    final val NoIPA = 109 // LLVM 23+
  }

  /** `ComdatSelectionKindCodes` */
  object Comdat {
    final val Any = 1
    final val ExactMatch = 2
    final val Largest = 3
    final val NoDeduplicate = 4
    final val SameSize = 5
  }

  /** `StrtabCodes` */
  object Strtab {
    final val Blob = 1
  }

  /** `SymtabCodes` */
  object Symtab {
    final val Blob = 1
  }

  /** The flags of an instruction or a constant expression, as bitcode encodes them: the optional flags enums, each
   *  numbering its bits from 0, and `FastMathMap`.
   */
  type Flags = Int

  object Flags {
    // `OverflowingBinaryOperatorOptionalFlags`: add, sub, mul, shl; `TruncInstOptionalFlags`: trunc, LLVM 19+
    final val NoUnsignedWrap = 1 << 0
    final val NoSignedWrap = 1 << 1
    // `PossiblyExactOperatorOptionalFlags`: udiv, sdiv, lshr, ashr
    final val Exact = 1 << 0
    // `PossiblyDisjointInstOptionalFlags`: or
    final val Disjoint = 1 << 0 // LLVM 18+
    // `PossiblyNonNegInstOptionalFlags`: zext, uitofp
    final val NonNeg = 1 << 0 // LLVM 18+
    // `ICmpOptionalFlags`: icmp
    final val SameSign = 1 << 0 // LLVM 20+
    // `GetElementPtrOptionalFlags`: getelementptr
    final val GEPInbounds = 1 << 0 // LLVM 19+, bit 0 was `inbounds` alone before
    final val GEPNoUnsignedSignedWrap = 1 << 1 // LLVM 19+
    final val GEPNoUnsignedWrap = 1 << 2 // LLVM 19+
    // `AddrSpaceCastInstOptionalFlags` (ASCI_NON_NULL) is not in a release yet
    // `FastMathMap`: floating point operations, calls, phi and select
    // 1 << 0: UnsafeAlgebra, deprecated
    final val NoNaNs = 1 << 1
    final val NoInfs = 1 << 2
    final val NoSignedZeros = 1 << 3
    final val AllowReciprocal = 1 << 4
    final val AllowContract = 1 << 5
    final val ApproxFunc = 1 << 6
    final val AllowReassoc = 1 << 7
  }

  /** `CallMarkersFlags`: bit positions in the calling-convention field of call records */
  object Call {
    final val Tail = 0
    final val CallingConv = 1
    // 2 to 13: the rest of the calling convention
    final val MustTail = 14
    final val ExplicitType = 15
    final val NoTail = 16
    final val FastMath = 17

    /** The bit of the explicit function type in invoke records, after the calling convention */
    final val InvokeExplicitType = 13

    /** `MetadataOperandBundleValueMarker`: marks the metadata operands of an operand bundle */
    final val OperandBundleMetadata = 0x80000000L // LLVM 20+

    /** Pack the CCV flags field of a CALL record. */
    def packFlags(
        ccCode: Int,
        isTail: Boolean,
        isMustTail: Boolean,
        isNoTail: Boolean,
        hasFastMath: Boolean,
        explicitType: Boolean = true
    ): Long =
      (ccCode.toLong << CallingConv) |
        (if (explicitType) 1L << ExplicitType else 0L) |
        (if (isTail || isMustTail) 1L << Tail else 0L) |
        (if (isMustTail) 1L << MustTail else 0L) |
        (if (isNoTail) 1L << NoTail else 0L) |
        (if (hasFastMath) 1L << FastMath else 0L)

    /** Pack the CCV flags field of an INVOKE record. */
    def packInvokeFlags(ccCode: Int, explicitType: Boolean = true): Long =
      ccCode.toLong | (if (explicitType) 1L << InvokeExplicitType else 0L)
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

  /** `getEncodedLinkage`, and the numbers `getDecodedLinkage` still reads */
  object Linkage {
    final val External = 0
    // 1: weak, with an implicit comdat, deprecated
    final val Appending = 2
    final val Internal = 3
    // 4: linkonce, with an implicit comdat, deprecated
    // 5: dllimport, obsolete
    // 6: dllexport, obsolete
    final val ExternWeak = 7
    final val Common = 8
    final val Private = 9
    // 10: weak_odr, with an implicit comdat, deprecated
    // 11: linkonce_odr, with an implicit comdat, deprecated
    final val AvailableExternally = 12
    // 13: linker_private, obsolete
    // 14: linker_private_weak, obsolete
    // 15: linkonce_odr_autohide, obsolete
    final val Weak = 16
    final val WeakODR = 17
    final val LinkOnce = 18
    final val LinkOnceODR = 19
  }

  /** `getEncodedVisibility` */
  object Visibility {
    final val Default = 0
    final val Hidden = 1
    final val Protected = 2
  }

  /** `getEncodedDLLStorageClass` */
  object DLLStorageClass {
    final val Default = 0
    final val Import = 1
    final val Export = 2
  }

  /** `getEncodedThreadLocalMode` */
  object ThreadLocal {
    final val NotThreadLocal = 0
    final val GeneralDynamic = 1
    final val LocalDynamic = 2
    final val InitialExec = 3
    final val LocalExec = 4
  }

  /** `getEncodedUnnamedAddr` */
  object UnnamedAddr {
    final val None = 0
    final val Global = 1
    final val Local = 2
  }

  /** `CmpInst::Predicate`, written as it is */
  object Predicate {
    final val FloatFalse = 0
    final val FloatOeq = 1
    final val FloatOgt = 2
    final val FloatOge = 3
    final val FloatOlt = 4
    final val FloatOle = 5
    final val FloatOne = 6
    final val FloatOrd = 7
    final val FloatUno = 8
    final val FloatUeq = 9
    final val FloatUgt = 10
    final val FloatUge = 11
    final val FloatUlt = 12
    final val FloatUle = 13
    final val FloatUne = 14
    final val FloatTrue = 15
    // 16 to 31: unused
    final val IntEq = 32
    final val IntNe = 33
    final val IntUgt = 34
    final val IntUge = 35
    final val IntUlt = 36
    final val IntUle = 37
    final val IntSgt = 38
    final val IntSge = 39
    final val IntSlt = 40
    final val IntSle = 41
  }
}
