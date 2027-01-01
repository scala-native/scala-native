package scala.scalanative
package nir

import scala.util.hashing.MurmurHash3

/** Describes a lambda created with [[Op.Lambda]]. The linker synthesizes one
 *  class per [[shape]], see docs/contrib/nir.md.
 *
 *  @param reflectiveSig
 *    method with the precise parameter types of the lambda, found only by
 *    reflective calls. Not a part of the shape.
 */
final case class LambdaDescriptor(
    traits: Seq[Global.Top],
    sam: Sig,
    captureTypes: Seq[Type],
    bridges: Seq[Sig] = Nil,
    reflectiveSig: Option[Sig] = None
) {
  require(traits.nonEmpty, "lambda needs to implement at least 1 interface")

  /** Descriptor shared by all lambdas using [[className]] */
  lazy val shape: LambdaDescriptor =
    if (reflectiveSig.isEmpty) this else copy(reflectiveSig = None)

  /** Parameter (excluding receiver) and result types of the SAM method */
  lazy val (samParamTypes: Seq[Type], samResultType: Type) =
    LambdaDescriptor.methodTypes(sam)

  /** Type of the static implementation method passed to [[Op.Lambda]] */
  lazy val implType: Type.Function =
    Type.Function(captureTypes ++ samParamTypes, samResultType)

  /** Name of a static implementation method emitted by compiler plugins */
  def implName(enclosingClass: Global.Top, id: Local): Global.Member =
    enclosingClass.member(
      Sig.Method(
        LambdaDescriptor.ImplNamePrefix + id.id,
        implType.args :+ implType.ret,
        Sig.Scope.PublicStatic
      )
    )

  /** Name of the class synthesized by the linker for this shape */
  lazy val className: Global.Top =
    if (shape ne this) shape.className
    else {
      val captureCodes = captureTypes.map(LambdaDescriptor.typeCode).mkString
      val hash = MurmurHash3.orderedHash(
        (traits.map(_.id) ++ (sam +: bridges).map(_.mangle)).iterator
      )
      Global.Top(
        // Capture codes are upper-case, hash is lower-case hex
        traits.head.id + LambdaDescriptor.ClassNameInfix + captureCodes +
          java.lang.Integer.toHexString(hash)
      )
    }

  /** Subclass of [[className]] calling implementations through a pointer */
  lazy val genericClassName: Global.Top = Global.Top(className.id + "$Fn")

  /** Static type of [[Op.Lambda]], synthesized classes never appear in NIR */
  def resultType: Type.Ref =
    Type.Ref(traits.head, exact = false, nullable = false)

  /** Subclass of [[className]] dedicated to the given implementation */
  def specializedClassName(impl: Global.Member): Global.Top =
    impl.sig.unmangled match {
      // `<EnclosingClass>$$Lambda$$<N>` for `$lambda$<N>`, distinct from
      // classes emitted by compiler plugins, see LambdaDescriptor.anonymousClass
      case Sig.Method(id, _, _)
          if id.startsWith(LambdaDescriptor.ImplNamePrefix) =>
        Global.Top(
          impl.top.id + LambdaDescriptor.ClassNameInfix + "$" +
            id.stripPrefix(LambdaDescriptor.ImplNamePrefix)
        )
      case _ =>
        Global.Top(
          className.id + "$" +
            java.lang.Integer.toHexString(MurmurHash3.stringHash(impl.mangle))
        )
    }

  lazy val implField: Global.Member =
    genericClassName.member(LambdaDescriptor.ImplFieldSig)
  lazy val captureFields: IndexedSeq[Global.Member] =
    captureTypes.indices.map(i =>
      className.member(LambdaDescriptor.captureFieldSig(i))
    )
  def captureField(idx: Int): Global.Member = captureFields(idx)
}

object LambdaDescriptor {
  final val ClassNameInfix = "$$Lambda$"

  /** Prefix of names of lambda implementation methods emitted by compiler */
  final val ImplNamePrefix = "$lambda$"

  /** `scala.FunctionN` taking and returning references, without captures */
  def function(arity: Int): LambdaDescriptor = LambdaDescriptor(
    traits = Seq(Global.Top(s"scala.Function$arity")),
    sam = Sig.Method("apply", Seq.fill(arity + 1)(Rt.Object)),
    captureTypes = Nil
  )

  /** Class emitted by compiler plugins for a closure which can't use
   *  [[Op.Lambda]]. It has no JVM class, so it is stored in the NIR file of the
   *  enclosing class, see [[serialization.groupByFile]].
   */
  def anonymousClass(enclosingClass: Global.Top, id: Local): Global.Top =
    Global.Top(enclosingClass.id + ClassNameInfix + id.id)

  /** Enclosing class of an [[anonymousClass]], None for other classes */
  def enclosingClass(anonymousClass: Global.Top): Option[Global.Top] = {
    val id = anonymousClass.id
    val infix = id.lastIndexOf(ClassNameInfix)
    def number = id.substring(infix + ClassNameInfix.length)
    if (infix > 0 && number.matches("[0-9]+"))
      Some(Global.Top(id.substring(0, infix)))
    else None
  }

  final val ImplFieldSig: Sig = Sig.Field("fn")

  /** Parameter (excluding receiver) and result types of a method signature */
  def methodTypes(sig: Sig): (Seq[Type], Type) = sig.unmangled match {
    case Sig.Method(_, tys :+ ret, _) => (tys, ret)
    case other                        =>
      throw new IllegalArgumentException(
        s"lambda SAM needs to be a method signature, got $other"
      )
  }

  /** Whether `bridge` can call `sam` adapting arguments and result by boxing,
   *  unboxing or casting
   */
  def canBridge(sam: Sig, bridge: Sig): Boolean = {
    val (samParams, samResult) = methodTypes(sam)
    val (params, result) = methodTypes(bridge)
    samParams.size == params.size &&
      params.zip(samParams).forall {
        case (from, to) => isAdaptable(from, to)
      } &&
      isAdaptable(samResult, result)
  }

  /** Box types of primitives which can be adapted to references */
  val boxTypes: Map[Type, Type.Ref] = Seq[Type](
    Type.Bool,
    Type.Char,
    Type.Byte,
    Type.Short,
    Type.Int,
    Type.Long,
    Type.Float,
    Type.Double
  ).map(ty => ty -> Type.box(ty).asInstanceOf[Type.Ref]).toMap

  private def isAdaptable(from: Type, to: Type): Boolean = (from, to) match {
    case _ if from == to                    => true
    case (_: Type.RefKind, _: Type.RefKind) => true
    case (prim, _: Type.RefKind)            => boxTypes.contains(prim)
    case (_: Type.RefKind, prim)            => boxTypes.contains(prim)
    case _                                  => false
  }
  def captureFieldSig(idx: Int): Sig = Sig.Field("c" + idx)

  /** Static instance shared by non-capturing lambdas of `impl` */
  def constantInstance(impl: Global.Member): Global.Member =
    impl.top.member(Sig.Generated(impl.sig.mangle + "$lambdaInstance"))

  /** References are captured as `java.lang.Object`, so lambdas capturing
   *  different references share a class. None for unsupported types.
   */
  def normalizeCaptureType(ty: Type): Option[Type] = ty match {
    case _: Type.RefKind            => Some(Rt.Object)
    case Type.Size | Type.Ptr       => Some(ty)
    case _: Type.Vector             => Some(ty)
    case _ if boxTypes.contains(ty) => Some(ty)
    case _                          => None
  }

  def isNormalizedCaptureType(ty: Type): Boolean =
    normalizeCaptureType(ty).contains(ty)

  private def typeCode(ty: Type): String = ty match {
    case Type.Bool   => "Z"
    case Type.Char   => "C"
    case Type.Byte   => "B"
    case Type.Short  => "S"
    case Type.Int    => "I"
    case Type.Long   => "J"
    case Type.Float  => "F"
    case Type.Double => "D"
    case Type.Size   => "N"
    case Type.Ptr    => "P"
    // Mangled, vectors of other sizes or lanes have other layouts
    case _: Type.Vector => ty.mangle
    case _              => "O"
  }
}
