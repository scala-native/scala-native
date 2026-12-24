import scala.scalanative.unsafe._

object Lib {
  // The first call into the library reads a system property, so SystemProperties
  // is initialised from here rather than from the main thread's startup.
  @exported("answer")
  def answer(): CInt =
    if (System.getProperty("java.version") != null) 42 else 0
}
