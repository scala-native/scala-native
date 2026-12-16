package scala.scalanative
package codegen
package llvm

import java.io.{BufferedWriter, ByteArrayOutputStream, OutputStreamWriter}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scala.collection.immutable.SortedMap
import scala.collection.mutable

import scala.scalanative.codegen.{Metadata => CodeGenMetadata}

/** Names of all defined methods, used to symbolicate stack traces without debug
 *  info. Layout (all fields 32-bit, little endian), read by symbolTable.c:
 *  {{{
 *  magic, version, count, stringsOffset
 *  count x { function - table, ownerOffset, methodOffset }
 *  NUL-terminated owner and method names
 *  }}}
 *  Entries are relative to the table start, so the table needs no dynamic
 *  relocations. Entries are in no particular order. symbolTable.c refers to the
 *  table by name, so it is linked also from a static library.
 *
 *  On ELF (see Config.hidesMangledSymbols) the table lists only the hidden
 *  functions with mangled names. Functions with C names stay exported, so
 *  dladdr names them, and may be preemptible in a shared library, so they
 *  cannot be referred to by a relative offset.
 */
private[codegen] object SymbolTableCodeGen {
  final val Magic = 0x54534e53 // "SNST"
  final val Version = 1
  final val FileName = "__symbolTable.ll"

  private final val HeaderSize = 16
  private final val EntrySize = 12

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
      outputDir: Path,
      withEntries: Boolean
  )(implicit meta: CodeGenMetadata): Path = {
    val out = new ByteArrayOutputStream()
    val writer = new BufferedWriter(new OutputStreamWriter(out, UTF_8))
    new Impl(env, assembly, withEntries).render(writer)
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
      assembly: Seq[nir.Defn],
      withEntries: Boolean
  )(implicit meta: CodeGenMetadata)
      extends AbstractCodeGen(env, Nil) {
    import meta.platform._

    override def sourceCodeCache: SourceCodeCache =
      throw new UnsupportedOperationException()

    def render(writer: java.io.Writer): Unit = {
      val hidden = meta.buildConfig.hidesMangledSymbols
      val defined = if (withEntries) assembly else Nil
      val functions = SortedMap(defined.collect {
        // Inlined at every direct call, so rarely a frame of its own
        case nir.Defn.Define(attrs, name: nir.Global.Member, _, _, _)
            if (attrs.inlineHint ne nir.Attr.AlwaysInline) &&
              !(hidden && hasCName(name)) =>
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
      offsetOf("") // Never empty
      val entries = functions.toSeq.map {
        case (symbol, name) =>
          // Functions with C names (e.g. main) have no owner, as with dladdr
          val owner = if (hasCName(name)) "" else name.owner.id
          (symbol, offsetOf(owner), offsetOf(methodName(name.sig)))
      }
      val bytes = strings.toByteArray()

      val i32 = types.i32
      val intPtr = types.int(sizeOfPtrBits)
      val entryType = types.struct(ir.TypeIds(i32, i32, i32), packed = true)
      val entriesType = types.array(entries.size, entryType)
      val bytesType = types.array(bytes.length, types.i8)
      val tableType = types.struct(
        ir.TypeIds(i32, i32, i32, i32, entriesType, bytesType),
        packed = true
      )
      def int(v: Int) = ir.Value.const(constants.int(i32, v))

      val attrs = ir.GlobalAttrs(
        visibility = if (hidden) ir.Visibility.Hidden else ir.Visibility.Default
      )
      val symbols = functions.keys.toSeq.map { symbol =>
        val id = moduleBuilder.function(
          symbol,
          types.function(types.void, ir.TypeIds.empty, varargs = false),
          attrs = attrs
        )
        moduleBuilder.place(id)
        symbol -> id
      }.toMap
      val table = moduleBuilder.variable(
        "__scalanative_symbol_table",
        tableType,
        isConstant = true,
        attrs.copy(align = ir.Alignment(4))
      )
      def asInt(g: ir.GlobalId) =
        ir.Value.const(
          moduleBuilder.castExpr(ir.CastOp.PtrToInt, ir.Value.global(g), intPtr)
        )
      def relative(symbol: String) = {
        val diff = ir.Value.const(
          moduleBuilder.binExpr(
            ir.BinaryOp.Sub,
            asInt(symbols(symbol)),
            asInt(table)
          )
        )
        if (is32Bit) diff
        else ir.Value.const(moduleBuilder.castExpr(ir.CastOp.Trunc, diff, i32))
      }
      val entryValues = entries.map {
        case (symbol, owner, method) =>
          ir.Value.const(
            moduleBuilder.aggregate(
              entryType,
              ir.Values(relative(symbol), int(owner), int(method))
            )
          )
      }
      moduleBuilder.setInitializer(
        table,
        ir.Value.const(
          moduleBuilder.aggregate(
            tableType,
            ir.Values(
              int(Magic),
              int(Version),
              int(entries.size),
              int(HeaderSize + entries.size * EntrySize),
              ir.Value.const(
                moduleBuilder.aggregate(entriesType, ir.Values(entryValues: _*))
              ),
              ir.Value.const(constants.data(bytesType, bytes))
            )
          )
        )
      )
      moduleBuilder.place(table)
      ir.TextWriter.write(moduleBuilder.finish(), writer)
    }
  }
}
