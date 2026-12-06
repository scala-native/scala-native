package scala.scalanative
package codegen
package llvm

import java.io.StringWriter
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scala.collection.mutable

import scala.scalanative.codegen.{GlobalSections, Metadata => CodeGenMetadata}
import scala.scalanative.util.ShowBuilder
import scala.scalanative.util.ShowBuilder.FileShowBuilder

/** Names of all defined methods, used to symbolicate stack traces without debug
 *  info. Layout (all fields 32-bit, little endian), read by symbolTable.c:
 *  {{{
 *  magic, version, count, stringsOffset
 *  count x { function - table, ownerOffset, methodOffset }
 *  NUL-terminated owner and method names
 *  }}}
 *  Entries are relative to the table start, so the table needs no dynamic
 *  relocations. Entries are in no particular order.
 */
private[codegen] object SymbolTableCodeGen {
  final val Magic = 0x54534e53 // "SNST"
  final val Version = 1
  final val FileName = "__symbolTable.ll"

  def methodName(sig: nir.Sig): String = sig.unmangled match {
    case nir.Sig.Method(id, _, _) => id
    case nir.Sig.Ctor(_)          => "<init>"
    case nir.Sig.Clinit           => "<clinit>"
    case nir.Sig.Proxy(id, _)     => id
    case nir.Sig.Extern(id)       => id
    case nir.Sig.Generated(id)    => id
    case nir.Sig.Duplicate(of, _) => methodName(of)
    case nir.Sig.Field(id, _)     => id
  }

  def apply(
      env: Map[nir.Global, nir.Defn],
      assembly: Seq[nir.Defn],
      outputDir: Path
  )(implicit meta: CodeGenMetadata): Path = {
    val writer = new StringWriter()
    new Impl(env, assembly).render(writer)
    val content = writer.toString.getBytes(StandardCharsets.UTF_8)
    val path = outputDir.resolve(FileName)
    def unchanged =
      Files.exists(path) &&
        java.util.Arrays.equals(Files.readAllBytes(path), content)
    // Keep the timestamp of unchanged IR, so it is not recompiled
    if (!unchanged) Files.write(path, content)
    path
  }

  private class Impl(
      env: Map[nir.Global, nir.Defn],
      assembly: Seq[nir.Defn]
  )(implicit meta: CodeGenMetadata)
      extends AbstractCodeGen(env, Nil) {
    import meta.platform

    override def sourceCodeCache: SourceCodeCache =
      throw new UnsupportedOperationException()

    def render(writer: java.io.Writer): Unit = {
      val functions = assembly
        .collect {
          // Inlined at every direct call, so rarely a frame of its own
          case nir.Defn.Define(attrs, name: nir.Global.Member, _, _, _)
              if attrs.inlineHint ne nir.Attr.AlwaysInline =>
            mangled(name) -> name
        }
        .toMap
        .toSeq
        .sortBy(_._1)

      val strings = new java.io.ByteArrayOutputStream()
      val stringOffsets = mutable.HashMap.empty[String, Int]
      def stringOffset(s: String): Int =
        stringOffsets.getOrElseUpdate(
          s, {
            val offset = strings.size()
            strings.write(s.getBytes(StandardCharsets.UTF_8))
            strings.write(0)
            offset
          }
        )
      val entries = functions.map {
        case (symbol, name) =>
          // Functions with C names (e.g. main) have no owner, as with dladdr
          val owner = if (symbol.startsWith("_S")) name.owner.id else ""
          (
            symbol,
            stringOffset(owner),
            stringOffset(methodName(name.sig))
          )
      }
      val bytes = strings.toByteArray()

      val headerSize = 16
      val entrySize = 12
      val stringsOffset = headerSize + entries.size * entrySize
      val entryTy = "<{ i32, i32, i32 }>"
      val entriesTy = s"[${entries.size} x $entryTy]"
      val stringsTy = s"[${bytes.length} x i8]"
      val tableTy = s"<{ i32, i32, i32, i32, $entriesTy, $stringsTy }>"
      val ptrTy = if (platform.useOpaquePointers) "ptr" else "void ()*"
      val intPtrTy = s"i${platform.sizeOfPtrBits}"
      val table = "@__scalanative_symbol_table"
      val tableAsInt =
        if (platform.useOpaquePointers) s"ptrtoint (ptr $table to $intPtrTy)"
        else s"ptrtoint ($tableTy* $table to $intPtrTy)"
      def relative(symbol: String) = {
        val diff =
          s"sub ($intPtrTy ptrtoint ($ptrTy @\"$symbol\" to $intPtrTy), $intPtrTy $tableAsInt)"
        if (platform.is32Bit) s"$intPtrTy $diff"
        else s"i32 trunc ($intPtrTy $diff to i32)"
      }

      val sb = new FileShowBuilder(writer)
      import sb._
      platform.targetTriple.foreach { target =>
        line(s"""target triple = "$target"""")
      }
      functions.foreach {
        case (symbol, _) => line(s"""declare void @"$symbol"()""")
      }
      val section = GlobalSections.SymbolTable.llvmName(meta.buildConfig)
      str(s"$table = private global $tableTy <{ ")
      str(s"i32 $Magic, i32 $Version, i32 ${entries.size}, ")
      str(s"i32 $stringsOffset, $entriesTy [")
      rep(entries, sep = ",") {
        case (symbol, owner, method) =>
          newline()
          str(
            s"  $entryTy <{ ${relative(symbol)}, i32 $owner, i32 $method }>"
          )
      }
      str(s"], $stringsTy c\"")
      bytes.foreach { b =>
        val c = b & 0xff
        if (c >= 0x20 && c < 0x7f && c != '"' && c != '\\') str(c.toChar)
        else str(f"\\$c%02X")
      }
      line(s"""\" }>, section "$section", align 4""")
      val usedTy = if (platform.useOpaquePointers) "ptr" else "i8*"
      val usedVal =
        if (platform.useOpaquePointers) table
        else s"bitcast ($tableTy* $table to i8*)"
      line(
        s"""@llvm.used = appending global [1 x $usedTy] [$usedTy $usedVal], section "llvm.metadata""""
      )
    }
  }
}
