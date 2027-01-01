package scala.scalanative
package annotation

/** Compiles a method for CPUs that have the given features, on top of the ones
 *  every CPU of the target has. Needed to call intrinsics of the target:
 *
 *  {{{
 *  import scala.scalanative.annotation.TargetFeature.AArch64
 *  import scala.scalanative.meta.CpuFeatures
 *
 *  @targetFeatures(AArch64.sha2)
 *  def sha256(state: Ptr[Int], block: Ptr[Byte]): Unit = ...
 *
 *  if (CpuFeatures.has(AArch64.sha2)) sha256(state, block)
 *  else portableSha256(state, block)
 *  }}}
 *
 *  The method must be called only when the CPU has the features, see
 *  [[scala.scalanative.meta.CpuFeatures]]. It is never inlined into methods
 *  that do not have all of them, so it can't be marked with `@alwaysinline`,
 *  nor be an `inline` method of Scala 3. Features are not inherited: functions
 *  defined in the method, lambdas included, do not have them.
 *
 *  @param features
 *    constants from [[TargetFeature]], or names used by LLVM with the
 *    architecture as a prefix, such as `"x86.amx-tile"`. Features of other
 *    architectures than the target's are skipped. Names without a prefix are
 *    passed to LLVM on every architecture. All of them have to be constants.
 */
final class targetFeatures(features: String*)
    extends scala.annotation.StaticAnnotation
