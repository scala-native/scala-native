// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import java.io.OutputStream

/** Writes a finished [[Module]] in one of LLVM's formats: [[TextWriter]] for `.ll`, a bitcode writer for `.bc` to come.
 *
 *  Writing a module being built, each function as soon as it is built, is text only ([[TextWriter.Stream]]): bitcode
 *  puts the module's metadata and value tables before the function blocks.
 */
private[scalanative] trait ModuleWriter {

  /** The extension of the files written, without the dot */
  def fileExtension: String

  def write(module: Module, out: OutputStream): Unit
}
