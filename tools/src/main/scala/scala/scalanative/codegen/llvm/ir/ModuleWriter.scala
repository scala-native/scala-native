// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import java.io.{ByteArrayOutputStream, OutputStream}
import java.nio.ByteBuffer

/** Writes a finished [[Module]] in one of LLVM's formats: [[TextWriter]] for `.ll`, [[BitcodeWriter]] for `.bc`.
 *
 *  Writing a module being built, each function as soon as it is built, is text only ([[TextWriter.Stream]]): bitcode
 *  puts the module's metadata and value tables before the function blocks.
 */
private[scalanative] trait ModuleWriter {

  /** The extension of the files written, without the dot */
  def fileExtension: String

  def write(module: Module, out: OutputStream): Unit

  /** The module as written. */
  def encode(module: Module): ByteBuffer = {
    val out = new ByteArrayOutputStream()
    write(module, out)
    ByteBuffer.wrap(out.toByteArray)
  }
}

private[scalanative] object ModuleWriter {

  /** The writer of textual IR if `textual`, of bitcode otherwise. */
  def apply(textual: Boolean): ModuleWriter = if (textual) TextWriter else BitcodeWriter
}
