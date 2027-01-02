package scala.scalanative
package meta

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.runtime.{CpuFeatureDetection, intrinsic}

/** Checks for features of the CPU, needed before calling methods annotated with
 *  [[scala.scalanative.annotation.targetFeatures]].
 */
object CpuFeatures {

  /** Whether the CPU that runs the program has the feature, and the operating
   *  system supports it.
   *
   *  The answer is known at link time when every CPU of the target has the
   *  feature, or when it belongs to another architecture. A branch of an `if`
   *  that is never taken is then not linked. This works in conditions joined
   *  with `&&`, `||` and `!` too, but not when the result is stored in a value
   *  first. Otherwise the CPU is asked at runtime, and the answer is reused by
   *  later checks. It is `false` where the operating system does not tell.
   *
   *  @param feature
   *    a constant from [[scala.scalanative.annotation.TargetFeature]], other
   *    arguments are compile errors
   */
  def has(feature: String): Boolean = intrinsic

  /** Whether the CPU has each of the features, the same as calls of [[has]]
   *  joined with `&&`. Use it before calling a method that needs more than one.
   *
   *  @param features
   *    at least one constant, see [[has]], a sequence can't be passed as `_*`
   */
  def hasAllOf(features: String*): Boolean = intrinsic

  /** Runtime part of the checks, called by code that the compiler plugin
   *  generates. See nir.TargetFeature.Detection for the parameters.
   */
  @alwaysinline
  private[scalanative] def isDetected(
      word: Int,
      mask: Int,
      osState: Int
  ): Boolean = {
    val words = CpuFeatureDetection.words
    (words(word) & mask) == mask && (words(0) & osState) == osState
  }
}
