package scala.scalanative.nio.fs

/** An output stream of a file which appears only when the stream is closed:
 *  `discard` closes it without creating or replacing the file.
 */
trait DiscardableOutput {
  def discard(): Unit
}
