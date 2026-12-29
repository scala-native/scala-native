package scala.scalanative
package runtime

import scala.scalanative.unsafe.{Ptr, extern, name}

/** Features of the CPU that runs the program. They are detected once, when the
 *  object is initialized by its first use.
 */
private[scalanative] object CpuFeatureDetection {

  /** Words described in cpuFeatures.c */
  val words: Ptr[Int] = Extern.detect()

  @extern
  private object Extern {
    @name("scalanative_detectCpuFeatures")
    def detect(): Ptr[Int] = extern
  }
}
