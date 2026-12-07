package scala.scalanative
package codegen
package llvm

import java.io.{BufferedWriter, ByteArrayOutputStream, OutputStreamWriter}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scala.collection.immutable.SortedMap
import scala.collection.mutable

import scala.scalanative.codegen.{GlobalSections, Metadata => CodeGenMetadata}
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

  private final val HeaderSize = 16
  private final val EntrySize = 12
  private final val EntryType = "<{ i32, i32, i32 }>"
  private final val Table = "@__scalanative_symbol_table"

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
    val out = new ByteArrayOutputStream()
    val writer = new BufferedWriter(new OutputStreamWriter(out, UTF_8))
    new Impl(env, assembly).render(writer)
    writer.flush()
    val content = out.toByteArray()
    val path = outputDir.resolve(FileName)
    def unchanged =
      Files.exists(path) && Files.size(path) == content.length &&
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
    import meta.platform._

    override def sourceCodeCache: SourceCodeCache =
      throw new UnsupportedOperationException()

    def render(writer: java.io.Writer): Unit = {
      val functions = SortedMap(assembly.collect {
        // Inlined at every direct call, so rarely a frame of its own
        case nir.Defn.Define(attrs, name: nir.Global.Member, _, _, _)
            if attrs.inlineHint ne nir.Attr.AlwaysInline =>
          mangled(name) -> name
      }: _*)

      val strings = new ByteArrayOutputStream()
      val offsets = mutable.HashMap.empty[String, Int]
      def offsetOf(s: String): Int = offsets.getOrElseUpdate(
        s, {
          val offset = strings.size()
          strings.write(s.getBytes(UTF_8))
          strings.write(0)
          offset
        }
      )
      val entries = functions.toSeq.map {
        case (symbol, name) =>
          // Functions with C names (e.g. main) have no owner, as with dladdr
          val owner = if (symbol.startsWith("_S")) name.owner.id else ""
          (symbol, offsetOf(owner), offsetOf(methodName(name.sig)))
      }
      val bytes = strings.toByteArray()

      val entriesType = s"[${entries.size} x $EntryType]"
      val tableType =
        s"<{ i32, i32, i32, i32, $entriesType, [${bytes.length} x i8] }>"
      val intPtr = s"i$sizeOfPtrBits"
      def asInt(ref: String, tpe: String) =
        if (useOpaquePointers) s"ptrtoint (ptr $ref to $intPtr)"
        else s"ptrtoint ($tpe* $ref to $intPtr)"
      def relative(symbol: String) = {
        val diff = s"sub ($intPtr ${asInt(s"""@"$symbol"""", "void ()")}, " +
          s"$intPtr ${asInt(Table, tableType)})"
        if (is32Bit) s"i32 $diff" else s"i32 trunc ($intPtr $diff to i32)"
      }

      implicit val sb: FileShowBuilder = new FileShowBuilder(writer)
      import sb._
      targetTriple.foreach(target => line(s"""target triple = "$target""""))
      functions.keys.foreach(symbol => line(s"""declare void @"$symbol"()"""))
      str(s"$Table = private global $tableType <{ ")
      str(s"i32 $Magic, i32 $Version, i32 ${entries.size}, ")
      str(s"i32 ${HeaderSize + entries.size * EntrySize}, $entriesType [")
      rep(entries, sep = ",") {
        case (symbol, owner, method) =>
          newline()
          str(
            s"  $EntryType <{ ${relative(symbol)}, i32 $owner, i32 $method }>"
          )
      }
      str(s"], [${bytes.length} x i8] ")
      // genByteString adds the last NUL itself
      genByteString(bytes.toSeq.init)
      val section = GlobalSections.SymbolTable.llvmName(meta.buildConfig)
      line(s""" }>, section "$section", align 4""")
      val used =
        if (useOpaquePointers) Table
        else s"bitcast ($tableType* $Table to i8*)"
      line(
        s"""@llvm.used = appending global [1 x $pointerType] [$pointerType $used], section "llvm.metadata""""
      )
    }
  }
}
