package scala.scalanative
package nscplugin

import scala.scalanative.nir.LinktimeCondition.SimpleCondition
import scala.scalanative.nir.TargetFeature.{Checkable, LinktimeProperty}

/** Arguments of `scala.scalanative.annotation.targetFeatures` and methods of
 *  `scala.scalanative.meta.CpuFeatures`, for both Scala 2 and Scala 3. An
 *  argument is None if it is not a constant.
 */
private[nscplugin] object TargetFeatures {
  object Messages {
    final val NotConstant =
      "Target features have to be string constants: literals, constants of `scala.scalanative.annotation.TargetFeature` or other `final val`s without a type"
    final val Empty =
      "`@targetFeatures` needs at least one feature"
    final val WithoutBody =
      "`@targetFeatures` can only be used on methods with a body"
    final val AlwaysInline =
      "`@targetFeatures` cannot be used with `@alwaysinline`: the method cannot be inlined into methods without the features, use `@inline` instead"
    final val InlineDef =
      "`@targetFeatures` cannot be used on `inline` methods: their body is expanded into methods without the features, use `@inline` instead"

    def disabled(name: String): String =
      s"Target feature can only be enabled, not disabled: $name"
    def invalidName(name: String): String =
      s"Invalid name of a target feature: '$name', expected a single name without a leading `+`"
    def notCheckable(name: String): String =
      s"Cannot check if the CPU has '$name', use one of the constants of `scala.scalanative.annotation.TargetFeature`"
  }

  private final val ValidName = "[A-Za-z0-9_]([A-Za-z0-9_.-]*[A-Za-z0-9_-])?"

  /** Attribute with the features passed to the annotation, or an error. */
  def attribute(
      args: Seq[Option[String]],
      hasBody: Boolean,
      isAlwaysInline: Boolean
  ): Either[String, nir.Attr.TargetFeatures] = {
    val names = args.flatten
    names.find(!_.matches(ValidName)) match {
      case _ if args.isEmpty                  => Left(Messages.Empty)
      case _ if names.size < args.size        => Left(Messages.NotConstant)
      case Some(name) if name.startsWith("-") => Left(Messages.disabled(name))
      case Some(name)             => Left(Messages.invalidName(name))
      case None if !hasBody       => Left(Messages.WithoutBody)
      case None if isAlwaysInline => Left(Messages.AlwaysInline)
      case None                   => Right(nir.Attr.TargetFeatures(names))
    }
  }

  /** Name of the feature to check for, or an error. */
  def checked(arg: Option[String]): Either[String, String] = arg match {
    case Some(name @ Checkable(_, _, _)) => Right(name)
    case Some(name)                      => Left(Messages.notCheckable(name))
    case None                            => Left(Messages.NotConstant)
  }

  /** Jumps to one of the labels if it is known at link time whether the CPU has
   *  the feature. Otherwise the code goes on in a new block, returned are the
   *  arguments for `CpuFeatures.isDetected`.
   */
  def genDetection(
      buf: nir.InstructionBuilder,
      feature: String,
      thenn: nir.Local,
      elsen: nir.Local
  )(implicit
      fresh: nir.Fresh,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Seq[nir.Val] = {
    import LinktimeProperty.{Detections, Presence}
    def jumpIf(presence: String, target: nir.Local): Unit = {
      val condition = SimpleCondition(
        propertyName = Presence(feature),
        comparison = nir.Comp.Ieq,
        value = nir.Val.String(presence)
      )
      val otherwise = fresh()
      buf.branchLinktime(condition, nir.Next(target), nir.Next(otherwise))
      buf.label(otherwise)
    }
    jumpIf(Presence.Always, thenn)
    jumpIf(Presence.Never, elsen)
    Detections.map { property =>
      val value =
        nir.Linktime.resolveProperty(property(feature), nir.Type.Int)
      buf.let(value, nir.Next.None)
    }
  }
}
