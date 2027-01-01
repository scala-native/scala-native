package scala.scalanative
package build

import scala.scalanative.nir.TargetFeature._

/** Resolves names of CPU features, see `nir.TargetFeature`, for the target. */
private[scalanative] object TargetFeatures {

  /** LLVM names of the features that a method needs on top of the ones all CPUs
   *  of the target have. A feature of another architecture is skipped: the
   *  method can be called only where a check of the CPU fails. Names without a
   *  prefix are used as they are.
   *
   *  None are left if every method of the program has them all, the method is
   *  then like any other.
   */
  def resolve(names: Seq[String])(implicit config: Config): Seq[String] = {
    val features = names
      .flatMap {
        case Prefixed(arch, feature) =>
          if (targets(arch)) Some(feature) else None
        case feature => Some(feature)
      }
      .distinct
      .filterNot(guaranteed)
    // Added here, not in codegen, so that it is a part of the definition and
    // incremental builds notice it
    if (features.exists(_.startsWith("avx512")))
      (features ++ config.wideRegistersFeatures.filterNot(guaranteed)).distinct
    else features
  }

  /** Whether CPUs of the target have the feature, one of the values in
   *  `LinktimeProperty.Presence`.
   */
  def presence(arch: Architecture, feature: String)(implicit
      config: Config
  ): String = {
    import LinktimeProperty.Presence._
    if (!targets(arch)) Never
    else if (guaranteed(feature)) Always
    else Unknown
  }

  /** Size in bytes of the largest vectors that all generated code can keep in
   *  one register, and use with every operation.
   */
  def vectorSize(implicit config: Config): Int = {
    // Integers and floats differ only in AVX without AVX2. NEON has 128 bits, and
    // the size of SVE is not known here
    def has(feature: String) = targets(X86) && guaranteed(feature)
    // The first versions of AVX and AVX-512 do not have all types of lanes
    if (has("avx512bw")) 64
    else if (has("avx2")) 32
    else 16
  }

  /** Whether all generated code can use the feature. */
  private def guaranteed(feature: String)(implicit config: Config): Boolean =
    config.guaranteedTargetFeatures.contains(feature)

  private def targets(arch: Architecture)(implicit config: Config): Boolean = {
    import TargetTriple.{Arch => TargetArch}
    config.compilerConfig.configuredOrDetectedTriple.arch match {
      case TargetArch.x86 | TargetArch.x86_64 => arch == X86
      case TargetArch.aarch64 | TargetArch.aarch64_be | TargetArch.aarch64_32 =>
        arch == AArch64
      case _ => false
    }
  }

  /** Names enabled in the value of LLVM's `target-features` attribute. */
  private[build] def enabled(attribute: String): Set[String] =
    attribute
      .split(',')
      .collect { case name if name.startsWith("+") => name.drop(1) }
      .toSet
}
