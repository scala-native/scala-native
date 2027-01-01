package scala.scalanative
package nscplugin

import dotty.tools.dotc.core
import dotty.tools.dotc.core.Flags.Opaque
import dotty.tools.dotc.util.Property.StickyKey
import scala.annotation.{threadUnsafe => tu}

import core.Contexts._
import core.Names._
import core.Symbols._
import core.Types._

import NirGenUtil.ContextCached

object NirDefinitions {
  private val cached = ContextCached(NirDefinitions())
  def get(using Context): NirDefinitions = cached.get
  object NonErasedType extends StickyKey[Type]
  object NonErasedTypes extends StickyKey[List[Type]]
  object VarArgType extends StickyKey[Type]
}

// scalafmt: { maxColumn = 120}
final class NirDefinitions()(using ctx: Context) {
  // Native library
  // Annotations
  @tu lazy val AlwaysInlineClass = requiredClass("scala.scalanative.annotation.alwaysinline")
  @tu lazy val TargetFeaturesClass = requiredClass("scala.scalanative.annotation.targetFeatures")
  @tu lazy val NoOptimizeClass = requiredClass("scala.scalanative.annotation.nooptimize")
  @tu lazy val NoSpecializeClass = requiredClass("scala.scalanative.annotation.nospecialize")

  @tu lazy val StubClass = requiredClass("scala.scalanative.annotation.stub")
  @tu lazy val AlignClass = requiredClass("scala.scalanative.annotation.align")
  @tu lazy val SafePublishClass = requiredClass("scala.scalanative.annotation.safePublish")
  @tu lazy val NameClass = requiredClass("scala.scalanative.unsafe.name")
  @tu lazy val ByAddressClass = requiredClass("scala.scalanative.unsafe.byAddress")
  @tu lazy val LinkClass = requiredClass("scala.scalanative.unsafe.link")
  @tu lazy val LinkCppRuntimeClass = requiredClass("scala.scalanative.unsafe.linkCppRuntime")
  @tu lazy val DefineClass = requiredClass("scala.scalanative.unsafe.define")
  @tu lazy val ExternClass = requiredClass("scala.scalanative.unsafe.extern")
  @tu lazy val NonExternClass = requiredClass("scala.scalanative.annotation.nonExtern")
  @tu lazy val BlockingClass = requiredClass("scala.scalanative.unsafe.blocking")
  @tu lazy val StructClass = requiredClass("scala.scalanative.runtime.struct")
  @tu lazy val ResolvedAtLinktimeClass = requiredClass("scala.scalanative.unsafe.resolvedAtLinktime")
  @tu lazy val ExportedClass = requiredClass("scala.scalanative.unsafe.exported")
  @tu lazy val ExportAccessorsClass = requiredClass("scala.scalanative.unsafe.exportAccessors")

  // Unsigned types
  @tu lazy val UByteClass = requiredClass("scala.scalanative.unsigned.UByte")
  @tu lazy val UShortClass = requiredClass("scala.scalanative.unsigned.UShort")
  @tu lazy val UIntClass = requiredClass("scala.scalanative.unsigned.UInt")
  @tu lazy val ULongClass = requiredClass("scala.scalanative.unsigned.ULong")
  @tu lazy val SizeClass = requiredClass("scala.scalanative.unsafe.Size")
  @tu lazy val USizeClass = requiredClass("scala.scalanative.unsigned.USize")
  @tu lazy val RawSizeClass = requiredClass("scala.scalanative.runtime.RawSize")

  @tu lazy val USizeModule = requiredModule("scala.scalanative.unsigned.USize")
  @tu lazy val USize_fromUByte = USizeModule.requiredMethod("ubyteToUSize")
  @tu lazy val USize_fromUShort = USizeModule.requiredMethod("ushortToUSize")
  @tu lazy val USize_fromUInt = USizeModule.requiredMethod("uintToUSize")

  @tu lazy val SizeModule = requiredModule("scala.scalanative.unsafe.Size")
  @tu lazy val Size_fromByte = SizeModule.requiredMethod("byteToSize")
  @tu lazy val Size_fromShort = SizeModule.requiredMethod("shortToSize")
  @tu lazy val Size_fromInt = SizeModule.requiredMethod("intToSize")

  // Pointers
  @tu lazy val PtrClass = requiredClass("scala.scalanative.unsafe.Ptr")
  @tu lazy val RawPtrClass = requiredClass("scala.scalanative.runtime.RawPtr")

  // SIMD vectors
  @tu lazy val SimdIntrinsicsClass = requiredModule("scala.scalanative.runtime.SimdIntrinsics").moduleClass
  @tu lazy val SimdFunctionsClass = requiredModule("scala.scalanative.runtime.SimdFunctions").moduleClass
  @tu lazy val GenericSimdIntrinsicsClass =
    requiredModule("scala.scalanative.runtime.GenericSimdIntrinsics").moduleClass

  /** Value classes that opaque types `simd.Simd` and `simd.Mask` stand for. */
  @tu lazy val SimdClasses: Map[Symbol, nir.Type.Vector] = SimdOps.Types.map { (name, ty) =>
    requiredClass(s"scala.scalanative.runtime.${SimdOps.BoxedPrefix}$name") -> ty
  }.toMap

  /** Value class of a vector for its underlying type. Types of NIR cannot tell it: they are the same for signed and
   *  unsigned lanes and for masks.
   */
  @tu lazy val SimdClassOf: Map[Symbol, ClassSymbol] = SimdOps.Types.map { (name, _) =>
    requiredClass(s"scala.scalanative.runtime.${SimdOps.RawPrefix}$name") -> requiredClass(
      s"scala.scalanative.runtime.${SimdOps.BoxedPrefix}$name"
    )
  }.toMap

  /** Types underlying the value classes. Every compilation uses it, so it must not load the classes themselves. */
  @tu lazy val RawSimdTypes: Map[Symbol, nir.Type.Vector] = SimdOps.Types.map { (name, ty) =>
    requiredClass(s"scala.scalanative.runtime.${SimdOps.RawPrefix}$name") -> ty
  }.toMap

  /** Value class of `simd.Simd` or `simd.Mask` with the given arguments, unless their shape is unknown or not
   *  supported. Needed only before erasure.
   */
  def simdClass(tpe: Type)(using Context): Option[ClassSymbol] =
    if (!isSimdType(tpe)) None
    else {
      val erased = core.TypeErasure.erasure(tpe)(using ctx.withPhase(ctx.base.erasurePhase))
      Option.when(SimdClasses.contains(erased.typeSymbol))(erased.typeSymbol.asClass)
    }

  /** Whether it is `simd.Simd` or `simd.Mask` that would be represented by an object. */
  def hasUnknownShape(tpe: Type)(using Context): Boolean =
    isSimdType(tpe) && simdClass(tpe).isEmpty

  def isSimdType(tpe: Type)(using Context): Boolean = {
    val sym = tpe.widenDealias.typeSymbol
    sym.isOpaqueAlias && {
      val name = sym.name.toString
      name == "Simd" || name == "Mask"
    } && sym.enclosingPackageClass.fullName.toString == "scala.scalanative.simd"
  }

  @tu lazy val ObjectsModuleClass = requiredModule("java.util.Objects").moduleClass

  private lazy val CFuncPtrNNames = (0 to 22).map("scala.scalanative.unsafe.CFuncPtr" + _)
  @tu lazy val CFuncPtrClass = requiredClass("scala.scalanative.unsafe.CFuncPtr")
  @tu lazy val CFuncPtrNClass = CFuncPtrNNames.map(requiredClass)
  @tu lazy val CFuncPtrNModules = CFuncPtrNNames.map(requiredModule)
  @tu lazy val CFuncPtr_apply = CFuncPtrNClass.map(_.requiredMethod("apply"))
  @tu lazy val CFuncPtr_fromScalaFunction = CFuncPtrNModules.map(_.requiredMethod("fromScalaFunction"))

  @tu lazy val CStructClasses = (0 to 22).map(n => requiredClass("scala.scalanative.unsafe.CStruct" + n))
  @tu lazy val CArrayClass = requiredClass("scala.scalanative.unsafe.CArray")

  // Unsafe package
  @tu lazy val UnsafePackageVal = requiredPackage("scala.scalanative.unsafe")
  @tu lazy val UnsafePackage = UnsafePackageVal.moduleClass.asClass
  @tu lazy val UnsafePackage_extern = UnsafePackageVal.requiredMethod("extern")
  @tu lazy val UnsafePackage_externRedirect = UnsafePackageVal.requiredMethod("externRedirect")
  @tu lazy val UnsafePackage_resolved = UnsafePackageVal.requiredMethod("resolved")
  @tu lazy val UnsafePackageCompatClass = requiredClass("scala.scalanative.unsafe.UnsafePackageCompat")
  @tu lazy val LayoutStackallocMethods =
    (UnsafePackageCompatClass.alternatives("stackalloc") ++ Intrinsics_stackallocAlts).toSet
  @tu lazy val LayoutMethods = LayoutStackallocMethods ++ Set(
    UnsafePackageCompatClass.requiredMethod("sizeOf"),
    UnsafePackageCompatClass.requiredMethod("alignmentOf"),
    Intrinsics_sizeOf,
    Intrinsics_alignmentOf
  )

  @tu lazy val CQuoteClass = UnsafePackage.requiredClass("CQuote")
  @tu lazy val CQuote_c = CQuoteClass.requiredMethod("c")

  @tu lazy val NatModule = requiredModule("scala.scalanative.unsafe.Nat")
  @tu lazy val NatBaseClasses = (0 to 9).map(n => NatModule.requiredClass(s"_$n"))
  @tu lazy val NatDigitClasses = (2 to 9).map(n => NatModule.requiredClass(s"Digit$n"))

  // Native runtime package
  @tu lazy val RuntimePackageClass = requiredModule("scala.scalanative.runtime.package")
  @tu lazy val RuntimePackage_enterMonitor = RuntimePackageClass.requiredMethod("enterMonitor")
  @tu lazy val RuntimePackage_exitMonitor = RuntimePackageClass.requiredMethod("exitMonitor")
  @tu lazy val RuntimePackage_throwInvocationTarget = RuntimePackageClass.requiredMethod("throwInvocationTarget")
  @tu lazy val RuntimePackage_fromRawSize = RuntimePackageClass.requiredMethod("fromRawSize")
  @tu lazy val RuntimePackage_fromRawUSize = RuntimePackageClass.requiredMethod("fromRawUSize")

  @tu lazy val RuntimePackage_toRawSizeAlts = RuntimePackageClass
    .alternatives("toRawSize")
    .ensuring(_.size == 2)

  @tu lazy val RuntimeSafeZoneAllocatorModuleRef = requiredModuleRef("scala.scalanative.runtime.SafeZoneAllocator")
  @tu lazy val RuntimeSafeZoneAllocatorModule = RuntimeSafeZoneAllocatorModuleRef.symbol
  @tu lazy val RuntimeSafeZoneAllocator_allocate = optional(RuntimeSafeZoneAllocatorModule.requiredMethod("allocate"))

  // Runtime intriniscs
  @tu lazy val IntrinsicMarker = RuntimePackageClass.requiredMethod("intrinsic")
  @tu lazy val IntrinsicsModule = requiredModule("scala.scalanative.runtime.Intrinsics")
  @tu lazy val IntrinsicsInternalModule = requiredModule("scala.scalanative.runtime.Intrinsics.internal")
  @tu lazy val Intrinsics_divUInt = IntrinsicsModule.requiredMethod("divUInt")
  @tu lazy val Intrinsics_divULong = IntrinsicsModule.requiredMethod("divULong")
  @tu lazy val Intrinsics_remUInt = IntrinsicsModule.requiredMethod("remUInt")
  @tu lazy val Intrinsics_remULong = IntrinsicsModule.requiredMethod("remULong")
  @tu lazy val Intrinsics_byteToUInt = IntrinsicsModule.requiredMethod("byteToUInt")
  @tu lazy val Intrinsics_byteToULong = IntrinsicsModule.requiredMethod("byteToULong")
  @tu lazy val Intrinsics_shortToUInt = IntrinsicsModule.requiredMethod("shortToUInt")
  @tu lazy val Intrinsics_shortToULong = IntrinsicsModule.requiredMethod("shortToULong")
  @tu lazy val Intrinsics_intToULong = IntrinsicsModule.requiredMethod("intToULong")
  @tu lazy val Intrinsics_uintToFloat = IntrinsicsModule.requiredMethod("uintToFloat")
  @tu lazy val Intrinsics_ulongToFloat = IntrinsicsModule.requiredMethod("ulongToFloat")
  @tu lazy val Intrinsics_uintToDouble = IntrinsicsModule.requiredMethod("uintToDouble")
  @tu lazy val Intrinsics_ulongToDouble = IntrinsicsModule.requiredMethod("ulongToDouble")
  @tu lazy val Intrinsics_loadBool = IntrinsicsModule.requiredMethod("loadBoolean")
  @tu lazy val Intrinsics_loadChar = IntrinsicsModule.requiredMethod("loadChar")
  @tu lazy val Intrinsics_loadByte = IntrinsicsModule.requiredMethod("loadByte")
  @tu lazy val Intrinsics_loadShort = IntrinsicsModule.requiredMethod("loadShort")
  @tu lazy val Intrinsics_loadInt = IntrinsicsModule.requiredMethod("loadInt")
  @tu lazy val Intrinsics_loadLong = IntrinsicsModule.requiredMethod("loadLong")
  @tu lazy val Intrinsics_loadFloat = IntrinsicsModule.requiredMethod("loadFloat")
  @tu lazy val Intrinsics_loadDouble = IntrinsicsModule.requiredMethod("loadDouble")
  @tu lazy val Intrinsics_loadRawPtr = IntrinsicsModule.requiredMethod("loadRawPtr")
  @tu lazy val Intrinsics_loadRawSize = IntrinsicsModule.requiredMethod("loadRawSize")
  @tu lazy val Intrinsics_loadObject = IntrinsicsModule.requiredMethod("loadObject")
  @tu lazy val Intrinsics_storeBool = IntrinsicsModule.requiredMethod("storeBoolean")
  @tu lazy val Intrinsics_storeChar = IntrinsicsModule.requiredMethod("storeChar")
  @tu lazy val Intrinsics_storeByte = IntrinsicsModule.requiredMethod("storeByte")
  @tu lazy val Intrinsics_storeShort = IntrinsicsModule.requiredMethod("storeShort")
  @tu lazy val Intrinsics_storeInt = IntrinsicsModule.requiredMethod("storeInt")
  @tu lazy val Intrinsics_storeLong = IntrinsicsModule.requiredMethod("storeLong")
  @tu lazy val Intrinsics_storeFloat = IntrinsicsModule.requiredMethod("storeFloat")
  @tu lazy val Intrinsics_storeDouble = IntrinsicsModule.requiredMethod("storeDouble")
  @tu lazy val Intrinsics_storeRawPtr = IntrinsicsModule.requiredMethod("storeRawPtr")
  @tu lazy val Intrinsics_storeRawSize = IntrinsicsModule.requiredMethod("storeRawSize")
  @tu lazy val Intrinsics_storeObject = IntrinsicsModule.requiredMethod("storeObject")
  def Intrinsics_alternatives(name: String): Seq[Symbol] =
    IntrinsicsModule.alternatives(name)
  @tu lazy val Intrinsics_elemRawPtr = IntrinsicsModule.info
    .member(termName("elemRawPtr"))
    .alternatives
    .map(_.symbol)
    .ensuring(_.size == 2)
  @tu lazy val Intrinsics_castRawPtrToObject = IntrinsicsModule.requiredMethod("castRawPtrToObject")
  @tu lazy val Intrinsics_castObjectToRawPtr = IntrinsicsModule.requiredMethod("castObjectToRawPtr")
  @tu lazy val Intrinsics_castIntToFloat = IntrinsicsModule.requiredMethod("castIntToFloat")
  @tu lazy val Intrinsics_castFloatToInt = IntrinsicsModule.requiredMethod("castFloatToInt")
  @tu lazy val Intrinsics_castLongToDouble = IntrinsicsModule.requiredMethod("castLongToDouble")
  @tu lazy val Intrinsics_castDoubleToLong = IntrinsicsModule.requiredMethod("castDoubleToLong")
  @tu lazy val Intrinsics_castRawPtrToInt = IntrinsicsModule.requiredMethod("castRawPtrToInt")
  @tu lazy val Intrinsics_castRawPtrToLong = IntrinsicsModule.requiredMethod("castRawPtrToLong")
  @tu lazy val Intrinsics_castIntToRawPtr = IntrinsicsModule.requiredMethod("castIntToRawPtr")
  @tu lazy val Intrinsics_castLongToRawPtr = IntrinsicsModule.requiredMethod("castLongToRawPtr")
  @tu lazy val Intrinsics_castRawSizeToInt = IntrinsicsModule.requiredMethod("castRawSizeToInt")
  @tu lazy val Intrinsics_castRawSizeToLong = IntrinsicsModule.requiredMethod("castRawSizeToLong")
  @tu lazy val Intrinsics_castRawSizeToLongUnsigned = IntrinsicsModule.requiredMethod("castRawSizeToLongUnsigned")
  @tu lazy val Intrinsics_castIntToRawSize = IntrinsicsModule.requiredMethod("castIntToRawSize")
  @tu lazy val Intrinsics_castIntToRawSizeUnsigned = IntrinsicsModule.requiredMethod("castIntToRawSizeUnsigned")
  @tu lazy val Intrinsics_castLongToRawSize = IntrinsicsModule.requiredMethod("castLongToRawSize")
  @tu lazy val Intrinsics_stackallocAlts = IntrinsicsModule
    .alternatives("stackalloc")
    .ensuring(_.size == 2)
  @tu lazy val IntrinsicsInternal_stackalloc = IntrinsicsInternalModule.requiredMethod("stackalloc")
  @tu lazy val Intrinsics_classFieldRawPtr = IntrinsicsModule.requiredMethod("classFieldRawPtr")
  @tu lazy val IntrinsicsInternal_fieldRawPtr = IntrinsicsInternalModule.alternatives("fieldRawPtr")

  // scala.scalanative.concurrent.atomic
  @tu lazy val AtomicModule = requiredModule("scala.scalanative.concurrent.atomic")
  // AtomicInt and so on
  @tu lazy val AtomicClasses: Set[Symbol] = locally {
    // Not flattened yet
    given Context = ctx.withPhase(ctx.base.typerPhase)
    AtomicModule.moduleClass.info.decls.toList
      .filter(_.isClass)
      .map(_.info.member(termName("atomic")))
      .filter(_.exists)
      .map(_.info.finalResultType.typeSymbol)
      .toSet
  }

  /** Also an opaque alias of an atomic */
  def isAtomic(tpe: Type)(using Context): Boolean = tpe.widenDealias match {
    case tpe: TypeProxy if tpe.typeSymbol.is(Opaque) => isAtomic(tpe.translucentSuperType)
    case tpe                                         => AtomicClasses.contains(tpe.typeSymbol)
  }
  @tu lazy val Ptr_load = PtrClass.requiredMethod("unary_!")
  @tu lazy val RuntimePackage_toRawPtr = RuntimePackageClass.requiredMethod("toRawPtr")
  @tu lazy val FieldBindingClass = requiredClass("scala.scalanative.runtime.NativeVarHandle.FieldBinding")
  private def atomicFieldUpdaterFactory(name: String): Symbol =
    AtomicFieldUpdaterFactoryModule
      .alternatives(name)
      .find { method =>
        method.info.paramInfoss.flatten match {
          // Erase first so -Yexplicit-nulls flexible/nullable Java facade types still match FieldBinding.
          case List(input) => core.TypeErasure.erasure(input).typeSymbol == FieldBindingClass
          case _           => false
        }
      }
      .getOrElse(
        throw new IllegalStateException(
          s"Missing FieldBinding overload for AtomicFieldUpdater.$name"
        )
      )
  @tu lazy val AtomicFieldUpdaterFactoryModule = requiredModule("scala.scalanative.runtime.AtomicFieldUpdater")
  @tu lazy val AtomicFieldUpdater_createIntegerFieldUpdater =
    atomicFieldUpdaterFactory("createIntegerFieldUpdater")
  @tu lazy val AtomicFieldUpdater_createLongFieldUpdater =
    atomicFieldUpdaterFactory("createLongFieldUpdater")
  @tu lazy val AtomicFieldUpdater_createReferenceFieldUpdater =
    atomicFieldUpdaterFactory("createReferenceFieldUpdater")
  @tu lazy val AtomicIntegerFieldUpdaterModule = requiredModule("java.util.concurrent.atomic.AtomicIntegerFieldUpdater")
  @tu lazy val AtomicIntegerFieldUpdater_newUpdater = AtomicIntegerFieldUpdaterModule.requiredMethod("newUpdater")
  @tu lazy val AtomicLongFieldUpdaterModule = requiredModule("java.util.concurrent.atomic.AtomicLongFieldUpdater")
  @tu lazy val AtomicLongFieldUpdater_newUpdater = AtomicLongFieldUpdaterModule.requiredMethod("newUpdater")
  @tu lazy val AtomicReferenceFieldUpdaterModule =
    requiredModule("java.util.concurrent.atomic.AtomicReferenceFieldUpdater")
  @tu lazy val AtomicReferenceFieldUpdater_newUpdater = AtomicReferenceFieldUpdaterModule.requiredMethod("newUpdater")
  @tu lazy val MethodHandlesModule = requiredModule("java.lang.invoke.MethodHandles")
  @tu lazy val MethodHandles_lookup = MethodHandlesModule.requiredMethod("lookup")
  @tu lazy val MethodHandles_privateLookupIn = MethodHandlesModule.requiredMethod("privateLookupIn")
  @tu lazy val MethodHandlesLookupClass = MethodHandlesModule.requiredClass("Lookup")
  @tu lazy val MethodHandlesLookup_findVarHandle = MethodHandlesLookupClass.requiredMethod("findVarHandle")
  @tu lazy val MethodHandlesLookup_findStaticVarHandle = MethodHandlesLookupClass.requiredMethod("findStaticVarHandle")
  // Publishing can compile against the Java 8 API even when the compiler runs on a newer JDK.
  // Check Lookup first: loading VarHandle against that API can fail while resolving its JDK annotations.
  @tu lazy val VarHandleAvailable =
    MethodHandlesLookupClass.info.member(termName("findVarHandle")).exists &&
      MethodHandlesLookupClass.info.member(termName("findStaticVarHandle")).exists &&
      getClassIfDefined("java.lang.invoke.VarHandle").exists
  @tu lazy val VarHandleClass = requiredClass("java.lang.invoke.VarHandle")
  @tu lazy val VarHandleMemoryOrderModule = requiredModule("scala.scalanative.runtime.NativeVarHandle.MemoryOrder")
  @tu lazy val VarHandleMemoryOrderPlain = VarHandleMemoryOrderModule.requiredMethod("Plain")
  @tu lazy val VarHandleMemoryOrderVolatile = VarHandleMemoryOrderModule.requiredMethod("Volatile")
  @tu lazy val VarHandleMemoryOrderAcquire = VarHandleMemoryOrderModule.requiredMethod("Acquire")
  @tu lazy val VarHandleMemoryOrderRelease = VarHandleMemoryOrderModule.requiredMethod("Release")
  @tu lazy val VarHandleBitwiseOperationModule =
    requiredModule("scala.scalanative.runtime.NativeVarHandle.BitwiseOperation")
  @tu lazy val VarHandleBitwiseOperationOr = VarHandleBitwiseOperationModule.requiredMethod("Or")
  @tu lazy val VarHandleBitwiseOperationAnd = VarHandleBitwiseOperationModule.requiredMethod("And")
  @tu lazy val VarHandleBitwiseOperationXor = VarHandleBitwiseOperationModule.requiredMethod("Xor")
  @tu lazy val RuntimeVarHandleModule = requiredModule("scala.scalanative.runtime.VarHandle")
  @tu lazy val RuntimeVarHandle_createBooleanHandle = RuntimeVarHandleModule.requiredMethod("createBooleanHandle")
  @tu lazy val RuntimeVarHandle_createByteHandle = RuntimeVarHandleModule.requiredMethod("createByteHandle")
  @tu lazy val RuntimeVarHandle_createShortHandle = RuntimeVarHandleModule.requiredMethod("createShortHandle")
  @tu lazy val RuntimeVarHandle_createCharHandle = RuntimeVarHandleModule.requiredMethod("createCharHandle")
  @tu lazy val RuntimeVarHandle_createIntHandle = RuntimeVarHandleModule.requiredMethod("createIntHandle")
  @tu lazy val RuntimeVarHandle_createLongHandle = RuntimeVarHandleModule.requiredMethod("createLongHandle")
  @tu lazy val RuntimeVarHandle_createFloatHandle = RuntimeVarHandleModule.requiredMethod("createFloatHandle")
  @tu lazy val RuntimeVarHandle_createDoubleHandle = RuntimeVarHandleModule.requiredMethod("createDoubleHandle")
  @tu lazy val RuntimeVarHandle_createReferenceHandle = RuntimeVarHandleModule.requiredMethod("createReferenceHandle")
  @tu lazy val NativeVarHandleAccessOperationModule =
    requiredModule("scala.scalanative.runtime.NativeVarHandle.AccessOperation")
  @tu lazy val NativeVarHandleClass = requiredClass("scala.scalanative.runtime.NativeVarHandle")
  @tu lazy val NativeVarHandle_get = NativeVarHandleClass.requiredMethod("getInt")
  @tu lazy val NativeVarHandle_set = NativeVarHandleClass.requiredMethod("setInt")
  @tu lazy val NativeVarHandle_compare = NativeVarHandleClass.requiredMethod("compareInt")
  @tu lazy val NativeVarHandle_weakCompare = NativeVarHandleClass.requiredMethod("weakCompareInt")
  @tu lazy val NativeVarHandle_compareExchange = NativeVarHandleClass.requiredMethod("compareExchangeInt")
  @tu lazy val NativeVarHandle_exchange = NativeVarHandleClass.requiredMethod("exchangeInt")
  @tu lazy val NativeVarHandle_add = NativeVarHandleClass.requiredMethod("addInt")
  @tu lazy val NativeVarHandle_bitwise = NativeVarHandleClass.requiredMethod("bitwiseInt")

  @tu lazy val Intrinsics_sizeOf = IntrinsicsModule.requiredMethod("sizeOf")
  @tu lazy val IntrinsicsInternal_sizeOf = IntrinsicsInternalModule.requiredMethod("sizeOf")
  @tu lazy val IntrinsicsInternal_withLayoutTag = IntrinsicsInternalModule.requiredMethod("withLayoutTag")
  @tu lazy val Intrinsics_alignmentOf = IntrinsicsModule.requiredMethod("alignmentOf")
  @tu lazy val IntrinsicsInternal_alignmentOf = IntrinsicsInternalModule.requiredMethod("alignmentOf")
  @tu lazy val Intrinsics_unsignedOfAlts =
    IntrinsicsModule
      .alternatives("unsignedOf")
      .ensuring(_.size == 5)

  // Runtime types
  @tu lazy val RuntimePrimitive: Map[Symbol, Symbol] = Map(
    defn.BooleanClass -> requiredClass("scala.scalanative.runtime.PrimitiveBoolean"),
    defn.CharClass -> requiredClass("scala.scalanative.runtime.PrimitiveChar"),
    defn.ByteClass -> requiredClass("scala.scalanative.runtime.PrimitiveByte"),
    defn.ShortClass -> requiredClass("scala.scalanative.runtime.PrimitiveShort"),
    defn.IntClass -> requiredClass("scala.scalanative.runtime.PrimitiveInt"),
    defn.LongClass -> requiredClass("scala.scalanative.runtime.PrimitiveLong"),
    defn.FloatClass -> requiredClass("scala.scalanative.runtime.PrimitiveFloat"),
    defn.DoubleClass -> requiredClass("scala.scalanative.runtime.PrimitiveDouble"),
    defn.UnitClass -> requiredClass("scala.scalanative.runtime.PrimitiveUnit")
  )
  @tu lazy val RuntimePrimitiveTypes: Set[Symbol] = RuntimePrimitive.values.toSet ++ Set(
    RawPtrClass,
    RawSizeClass
  )

  // Scala Native runtime boxes
  @tu lazy val RuntimeBoxesModule = requiredModule("scala.scalanative.runtime.Boxes")
  @tu lazy val BoxUnsignedMethod = Map[Symbol, Symbol](
    UByteClass -> RuntimeBoxesModule.requiredMethod("boxToUByte"),
    UShortClass -> RuntimeBoxesModule.requiredMethod("boxToUShort"),
    UIntClass -> RuntimeBoxesModule.requiredMethod("boxToUInt"),
    ULongClass -> RuntimeBoxesModule.requiredMethod("boxToULong"),
    USizeClass -> RuntimeBoxesModule.requiredMethod("boxToUSize")
  )
  @tu lazy val UnboxUnsignedMethod = Map[Symbol, Symbol](
    UByteClass -> RuntimeBoxesModule.requiredMethod("unboxToUByte"),
    UShortClass -> RuntimeBoxesModule.requiredMethod("unboxToUShort"),
    UIntClass -> RuntimeBoxesModule.requiredMethod("unboxToUInt"),
    ULongClass -> RuntimeBoxesModule.requiredMethod("unboxToULong"),
    USizeClass -> RuntimeBoxesModule.requiredMethod("unboxToUSize")
  )

  // Scala Native reflect
  @tu lazy val ReflectModule = requiredModule("scala.scalanative.reflect.Reflect")
  @tu lazy val Reflect_registerLoadableModuleClass =
    ReflectModule.requiredMethod("registerLoadableModuleClass")
  @tu lazy val Reflect_registerInstantiatableClass =
    ReflectModule.requiredMethod("registerInstantiatableClass")

  @tu lazy val EnableReflectiveInstantiationAnnotationClass =
    requiredClass("scala.scalanative.reflect.annotation.EnableReflectiveInstantiation")

  @tu lazy val ReflectSelectableClass = requiredClass("scala.reflect.Selectable")
  @tu lazy val ReflectSelectable_selectDynamic = ReflectSelectableClass.requiredMethod("selectDynamic")
  @tu lazy val ReflectSelectable_applyDynamic = ReflectSelectableClass.requiredMethod("applyDynamic")
  @tu lazy val ReflectSelectable_selectedValue = ReflectSelectableClass.requiredMethod("selectedValue")

  @tu lazy val Statics_anyHash = defn.staticsMethod(core.StdNames.nme.anyHash)
  @tu lazy val IntLikeClasses: Set[Symbol] =
    Set(defn.IntClass, defn.ShortClass, defn.ByteClass, defn.CharClass)

  // Java library
  @tu lazy val NObjectClass = requiredClass("scala.scalanative.runtime._Object")
  @tu lazy val NObject_init = NObjectClass.requiredMethod("<init>")

  @tu lazy val NStringClass = requiredClass("java.lang._String")
  @tu lazy val NStringModuleType = requiredModule("java.lang._String")

  @tu lazy val String_concat = defn.StringClass.requiredMethod("concat")
  @tu lazy val String_hashCode = defn.StringClass.requiredMethod(core.StdNames.nme.hashCode_)
  @tu lazy val String_equals = defn.StringClass.requiredMethod(core.StdNames.nme.equals_)

  @tu lazy val JavaUtilServiceLoader = requiredModule("java.util.ServiceLoader")
  @tu lazy val JavaUtilServiceLoaderLoad = JavaUtilServiceLoader.alternatives("load")
  @tu lazy val JavaUtilServiceLoaderLoadInstalled = JavaUtilServiceLoader.requiredMethod("loadInstalled")
  @tu lazy val CpuFeaturesModule = requiredModule("scala.scalanative.meta.CpuFeatures")
  @tu lazy val CpuFeatures_has = CpuFeaturesModule.requiredMethod("has")
  @tu lazy val CpuFeatures_isDetected = CpuFeaturesModule.requiredMethod("isDetected")

  @tu lazy val LinktimeIntrinsics = JavaUtilServiceLoaderLoad ++ Seq(JavaUtilServiceLoaderLoadInstalled)

  @tu lazy val jlStringBuilderRef = requiredClass("java.lang.StringBuilder")
  @tu lazy val jlStringBuilderType = jlStringBuilderRef.typeRef
  @tu lazy val jlStringBuilderAppendAlts = jlStringBuilderRef.info
    .decl(termName("append"))
    .alternatives
    .map(_.symbol)
  @tu lazy val jlStringBufferRef = requiredClass("java.lang.StringBuffer")
  @tu lazy val jlStringBufferType = jlStringBufferRef.typeRef
  @tu lazy val jlCharSequenceRef = requiredClass("java.lang.CharSequence")
  @tu lazy val jlCharSequenceType = jlCharSequenceRef.typeRef

  // Scala library & runtime
  @tu lazy val InlineClass = requiredClass("scala.inline")
  @tu lazy val NoInlineClass = requiredClass("scala.noinline")

  extension (sym: Symbol)
    def alternatives(member: String) = sym.info.member(termName(member)).alternatives.map(_.symbol)

  private transparent inline def optional[T](selector: => T) =
    try Some(selector)
    catch { case _: dotty.tools.dotc.core.TypeError => None }
}
