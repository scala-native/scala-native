// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import java.io.{OutputStream, OutputStreamWriter, StringWriter, Writer}
import java.nio.charset.StandardCharsets

import TextOutput.{allIdentChars, appendName}

/** How local values and blocks are named in text. */
private[scalanative] sealed trait LocalNaming
private[scalanative] object LocalNaming {

  /** The name hints, unnamed ones numbered. */
  case object Keep extends LocalNaming

  /** No names: every local and block numbered, as `%0`, `%1`, ... */
  case object Discard extends LocalNaming
}

private[scalanative] final case class TextOptions(localNaming: LocalNaming = LocalNaming.Keep)

/** Writes a [[Module]] as textual LLVM IR.
 *
 *  Layout: the target, then one line per entity, a blank line before each function definition, then the metadata.
 *  Metadata is numbered in the order it was created and written in the order it was defined, after the functions.
 *  Global names are always quoted, other names only if they must be. Nothing follows the last line.
 */
private[scalanative] object TextWriter extends ModuleWriter {

  def fileExtension: String = "ll"

  def write(module: Module, out: OutputStream): Unit =
    write(module, new OutputStreamWriter(out, StandardCharsets.UTF_8))

  def write(module: Module, out: Writer, options: TextOptions = TextOptions()): Unit = {
    val p = new Printer(module, new TextOutput(out), options)
    p.module(module, module.entities.length)
    p.metadata(module)
    p.out.flush()
  }

  /** The target and the first `count` entities of the module. */
  def writeEntities(module: Module, count: Int, out: Writer, options: TextOptions = TextOptions()): Unit = {
    val p = new Printer(module, new TextOutput(out), options)
    p.module(module, count)
    p.out.flush()
  }

  /** The metadata of the module. */
  def writeMetadata(module: Module, out: Writer, options: TextOptions = TextOptions()): Unit = {
    val p = new Printer(module, new TextOutput(out), options)
    p.metadata(module)
    p.out.flush()
  }

  /** Writes the entities of a module being built, each once final, to follow those `writeEntities` writes and precede
   *  the metadata.
   */
  final class Stream(module: ModuleView, out: Writer, options: TextOptions = TextOptions()) {
    private val p = new Printer(module, new TextOutput(out), options)
    def entity(e: Entity): Unit = p.entity(e)
    def flush(): Unit = p.out.flush()
  }

  def show(module: Module, options: TextOptions = TextOptions()): String = {
    val sw = new StringWriter
    write(module, sw, options)
    sw.toString
  }

  /** Appends the type as text, for messages. */
  def appendType(types: TypeTable, id: TypeId, sb: Appendable): Unit =
    types(id) match {
      case Type.Integer(bits)           => sb.append('i').append(bits.toString)
      case Type.Half                    => sb.append("half")
      case Type.BFloat                  => sb.append("bfloat")
      case Type.Float                   => sb.append("float")
      case Type.Double                  => sb.append("double")
      case Type.Ptr(as) if as.isDefault => sb.append("ptr")
      case Type.Ptr(as)                 =>
        sb.append("ptr addrspace(").append(as.number.toString).append(')')
      case Type.ArrayOf(n, e) =>
        sb.append('[').append(n.toString).append(" x ")
        appendType(types, e, sb)
        sb.append(']')
      case Type.VectorOf(n, e, scalable) =>
        sb.append('<')
        if (scalable) sb.append("vscale x ")
        sb.append(n.toString).append(" x ")
        appendType(types, e, sb)
        sb.append('>')
      case Type.Struct(fields, packed) =>
        sb.append(if (packed) "<{ " else "{ ")
        var i = 0
        while (i < fields.length) {
          if (i > 0) sb.append(", ")
          appendType(types, fields(i), sb)
          i += 1
        }
        sb.append(if (packed) " }>" else " }")
      case Type.Named(name) =>
        sb.append('%')
        appendName(name, sb)
      case Type.Function(ret, params, varargs) =>
        appendType(types, ret, sb)
        sb.append(" (")
        var i = 0
        while (i < params.length) {
          if (i > 0) sb.append(", ")
          appendType(types, params(i), sb)
          i += 1
        }
        if (varargs) sb.append(if (params.length > 0) ", ..." else "...")
        sb.append(')')
      case Type.Void     => sb.append("void")
      case Type.Label    => sb.append("label")
      case Type.Token    => sb.append("token")
      case Type.Metadata => sb.append("metadata")
    }

  private final class Printer(m: ModuleView, val out: TextOutput, options: TextOptions) {
    import m.{constants, types}

    // The function written, null while writing what belongs to the module
    private var body: FunctionBody = null
    // The brackets of aggregate constants
    private val ArrayBrackets = ("[ ", " ]")
    private val VectorBrackets = ("< ", " >")
    private val StructBrackets = ("{ ", " }")
    private val PackedStructBrackets = ("<{ ", " }>")

    // The numbers of the locals and blocks of the body, Named if named
    private final val Named = -1
    private var localNumbers: Array[Int] = _
    private var blockNumbers: Array[Int] = _
    private val discard = options.localNaming == LocalNaming.Discard

    /** The target and the first `count` entities. */
    def module(mod: Module, count: Int): Unit = {
      var first = true
      def line(): Unit = {
        if (!first) out.char('\n')
        first = false
      }
      if (mod.triple != null) {
        line()
        out.str("target triple = ")
        out.quoted(mod.triple)
      }
      var i = 0
      while (i < count) {
        entity(new Entity(mod.entities(i)))
        i += 1
      }
    }

    /** An entity on a line of its own, a definition after a blank line. */
    def entity(e: Entity): Unit = {
      out.char('\n')
      e.kind match {
        case Entity.Kind.Global =>
          m.global(GlobalId(e.index)) match {
            case f: Global.Function =>
              if (!f.isDeclaration) out.char('\n')
              function(f)
            case v: Global.Variable => variable(v)
            case a: Global.Alias    => alias(a)
          }
        case Entity.Kind.NamedType => namedType(TypeId(e.index))
        case _                     =>
          val c = m.comdat(ComdatId(e.index))
          out.char('$')
          out.quoted(c.name)
          out.str(" = comdat ")
          out.str(c.kind.name)
      }
    }

    // Types

    def ty(id: TypeId): Unit = types(id) match {
      case Type.Integer(bits)           => out.char('i'); out.int(bits)
      case Type.Ptr(as) if as.isDefault => out.str("ptr")
      case Type.Double                  => out.str("double")
      case Type.Float                   => out.str("float")
      case Type.Void                    => out.str("void")
      case Type.ArrayOf(n, e)           =>
        out.char('['); out.long(n); out.str(" x "); ty(e); out.char(']')
      case Type.Struct(fields, packed) =>
        out.str(if (packed) "<{ " else "{ ")
        var i = 0
        while (i < fields.length) {
          if (i > 0) out.str(", ")
          ty(fields(i))
          i += 1
        }
        out.str(if (packed) " }>" else " }")
      case Type.Named(name) => out.char('%'); out.name(name)
      case _                => appendType(types, id, out)
    }

    def namedType(id: TypeId): Unit = {
      ty(id)
      out.str(" = type ")
      val body = types.bodyOf(id)
      if (body == null) out.str("opaque")
      else ty(types.struct(body.fields, body.packed))
    }

    // Globals

    private def globalName(g: Global): Unit = {
      out.char('@')
      out.quoted(g.name)
    }

    private def prefix(a: GlobalAttrs, linkage: Boolean): Unit = {
      if (linkage) { out.str(a.linkage.name); out.char(' ') }
      if (a.dsoLocal) out.str("dso_local ")
      if (a.visibility != Visibility.Default) {
        out.str(a.visibility.name); out.char(' ')
      }
      if (a.dllStorage != DLLStorageClass.Default) {
        out.str(a.dllStorage.name); out.char(' ')
      }
      if (a.threadLocal != ThreadLocalMode.NotThreadLocal) {
        out.str(a.threadLocal.name); out.char(' ')
      }
      if (a.unnamedAddr != UnnamedAddr.None) {
        out.str(a.unnamedAddr.name); out.char(' ')
      }
    }

    /** The section, comdat and alignment, each after `separator`: a comma after a variable, a space after a function.
     */
    private def suffix(g: Global, a: GlobalAttrs, separator: String): Unit = {
      if (a.section != null) {
        out.str(separator); out.str("section "); out.quoted(a.section)
      }
      if (!a.comdat.isNone) {
        val c = m.comdat(a.comdat)
        out.str(separator)
        if (c.name == g.name) out.str("comdat")
        else { out.str("comdat($"); out.quoted(c.name); out.char(')') }
      }
      if (a.align.isSpecified) {
        out.str(separator); out.str("align "); out.int(a.align.bytes)
      }
    }

    def variable(v: Global.Variable): Unit = {
      val a = v.attrs
      globalName(v)
      out.str(" = ")
      prefix(a, linkage = a.linkage != Linkage.External || v.init.isNone)
      if (!a.addrSpace.isDefault) {
        out.str("addrspace("); out.int(a.addrSpace.number); out.str(") ")
      }
      out.str(if (v.isConstant) "constant " else "global ")
      if (v.init.isNone) ty(v.valueType)
      else typedValue(v.init)
      suffix(v, a, ", ")
    }

    def alias(a: Global.Alias): Unit = {
      globalName(a)
      out.str(" = ")
      prefix(a.attrs, linkage = a.attrs.linkage != Linkage.External)
      out.str("alias ")
      ty(a.valueType)
      out.str(", ")
      typedValue(a.aliasee)
    }

    private def attrSet(set: AttributeSetId, leadingSpace: Boolean, trailingSpace: Boolean): Unit = {
      val as = m.attributes.attributes(set)
      var i = 0
      while (i < as.length) {
        if (leadingSpace || i > 0) out.char(' ')
        as(i) match {
          case Attribute.Enum(k)       => out.str(k.name)
          case Attribute.IntAttr(k, v) =>
            out.str(k.name)
            if (k == AttributeKind.Align) { out.char(' '); out.long(v) }
            else { out.char('('); out.long(v); out.char(')') }
          case Attribute.TypeAttr(k, t) =>
            out.str(k.name); out.char('('); ty(t); out.char(')')
          case Attribute.Str(key, value) =>
            out.quoted(key)
            if (value.nonEmpty) { out.char('='); out.quoted(value) }
        }
        i += 1
      }
      if (trailingSpace && as.nonEmpty) out.char(' ')
    }

    def function(f: Global.Function): Unit = {
      val a = f.attrs
      val fnTy = types.functionType(f.valueType)
      val al = m.attributes(f.attributeList)
      val isDecl = f.isDeclaration
      out.str(if (isDecl) "declare " else "define ")
      prefix(a, linkage = a.linkage != Linkage.External)
      if (f.callingConv != CallingConv.C) callConv(f.callingConv)
      attrSet(al.ret, leadingSpace = false, trailingSpace = true)
      ty(fnTy.ret)
      out.char(' ')
      globalName(f)
      out.char('(')
      if (!isDecl) startBody(f.body)
      var i = 0
      while (i < fnTy.params.length) {
        if (i > 0) out.str(", ")
        ty(fnTy.params(i))
        attrSet(al.param(i), leadingSpace = true, trailingSpace = false)
        if (!isDecl) { out.char(' '); local(LocalId(i)) }
        i += 1
      }
      if (fnTy.varargs) out.str(if (fnTy.params.length > 0) ", ..." else "...")
      out.char(')')
      attrSet(al.fn, leadingSpace = true, trailingSpace = false)
      suffix(f, a, " ")
      if (!f.personality.isNone) {
        out.str(" personality ")
        typedValue(f.personality)
      }
      if (f.subprogram.isDefined) {
        out.str(" !dbg ")
        metadataOperand(f.subprogram)
      }
      if (!isDecl) {
        out.str(" {")
        blocks()
        out.str("\n}")
        body = null
      }
    }

    private def callConv(cc: CallingConv): Unit = cc match {
      case CallingConv.Fast => out.str("fastcc ")
      case CallingConv.Cold => out.str("coldcc ")
      case CallingConv.Tail => out.str("tailcc ")
      case _                => out.str("cc "); out.int(cc.code); out.char(' ')
    }

    // Bodies

    private def startBody(b: FunctionBody): Unit = {
      body = b
      localNumbers = new Array[Int](b.numLocals)
      blockNumbers = new Array[Int](b.blocks.length)
      var n = 0
      // The next number if unnamed, else Named
      def number(name: Name): Int =
        if (discard || !name.isDefined) { n += 1; n - 1 }
        else Named
      var i = 0
      while (i < b.numParams) {
        localNumbers(i) = number(b.localName(i))
        i += 1
      }
      var l = 0
      while (l < b.blockOrder.length) {
        val bi = b.blockOrder(l)
        val block = b.blocks(bi)
        blockNumbers(bi) = number(block.name)
        var j = block.start
        while (j < block.end) {
          val r = b.results(j)
          if (r >= 0) localNumbers(r) = number(b.localName(r))
          else if (Inst.producesValue(b.insts(j), types)) {
            // A value not used: LLVM numbers it all the same
            n += 1
          }
          j += 1
        }
        l += 1
      }
    }

    // Whether each part of names is made of identifier characters
    private final val Unknown: Byte = 0
    private final val Identifier: Byte = 1
    private final val NeedsQuotes: Byte = 2
    private var identParts = new Array[Byte](0)
    private def identPart(i: Int): Boolean = {
      if (i >= identParts.length)
        identParts = java.util.Arrays.copyOf(identParts, math.max(64, i * 2))
      if (identParts(i) == Unknown)
        identParts(i) =
          if (allIdentChars(m.name(i))) Identifier else NeedsQuotes
      identParts(i) == Identifier
    }

    private def nameHint(name: Name): Unit = {
      val p = m.name(name.prefix)
      val s = m.name(name.suffix)
      val n = name.number
      val first =
        if (p.nonEmpty) p.charAt(0)
        else if (n >= 0) '0'
        else if (s.nonEmpty) s.charAt(0)
        else '0'
      if (first >= '0' && first <= '9' || !identPart(name.prefix) ||
          !identPart(name.suffix)) {
        // Rare: build the name to quote it
        out.quoted(p + (if (n >= 0) n.toString else "") + s)
      } else {
        out.str(p)
        if (n >= 0) out.long(n)
        out.str(s)
      }
    }

    private def local(id: LocalId): Unit = {
      out.char('%')
      val n = localNumbers(id.raw)
      if (n != Named) out.int(n) else nameHint(body.localName(id.raw))
    }

    private def blockLabel(id: BlockId): Unit = {
      val n = blockNumbers(id.raw)
      if (n != Named) out.int(n) else nameHint(body.blocks(id.raw).name)
    }

    private def blockRef(id: BlockId): Unit = {
      out.str("label %")
      blockLabel(id)
    }

    private def blocks(): Unit = {
      val b = body
      var l = 0
      while (l < b.blockOrder.length) {
        val bi = b.blockOrder(l)
        val block = b.blocks(bi)
        out.char('\n')
        blockLabel(BlockId(bi))
        out.char(':')
        var i = block.start
        while (i < block.end) {
          out.str("\n  ")
          val r = b.results(i)
          if (r >= 0) { local(LocalId(r)); out.str(" = ") }
          inst(b.insts(i))
          if (b.attachments != null && b.attachments(i) >= 0) {
            val start = b.attachments(i)
            val count = b.attachmentPool(start)
            var k = 0
            while (k < count) {
              out.str(", !")
              out.str(MetadataKind.byId(b.attachmentPool(start + 1 + 2 * k)).name)
              out.char(' ')
              metadataOperand(MetadataRef(b.attachmentPool(start + 2 + 2 * k)))
              k += 1
            }
          }
          val loc = b.debugLoc(i)
          if (!loc.isNone) {
            out.str(", !dbg !")
            out.int(b.locSlot(loc.raw))
          }
          i += 1
        }
        l += 1
      }
    }

    private def typeOf(v: Value): TypeId =
      if (v.isLocal) body.localType(v.local) else m.operandType(v)

    private def typedValue(v: Value): Unit = {
      if (v.isMetadata) { out.str("metadata "); metadataOperand(v.metadata) }
      else {
        ty(typeOf(v))
        out.char(' ')
        value(v)
      }
    }

    private def value(v: Value): Unit = v.kind match {
      case Value.Kind.Local  => local(v.local)
      case Value.Kind.Global => globalName(m.global(v.global))
      case Value.Kind.Const  => constant(v.const)
      case _                 => metadataOperand(v.metadata)
    }

    private def values(vs: Values, typed: Boolean): Unit = {
      var i = 0
      while (i < vs.length) {
        if (i > 0) out.str(", ")
        if (typed) typedValue(vs(i)) else value(vs(i))
        i += 1
      }
    }

    private def constant(id: ConstId): Unit = constants(id) match {
      case Constant.Int(t, v) =>
        if (t == types.i1) out.str(if (v != 0) "true" else "false")
        else out.long(v)
      case Constant.WideInt(_, words) =>
        val bytes = new Array[Byte](words.length * 8)
        var i = 0
        while (i < words.length) {
          var b = 0
          while (b < 8) {
            bytes(bytes.length - 1 - (i * 8 + b)) = (words(i) >>> (8 * b)).toByte
            b += 1
          }
          i += 1
        }
        out.str(new java.math.BigInteger(bytes).toString)
      case Constant.FloatingPoint(t, bits) =>
        types(t) match {
          case Type.Double =>
            out.str("0x"); out.str(java.lang.Long.toHexString(bits))
          case Type.Float =>
            val d = java.lang.Float.intBitsToFloat(bits.toInt).toDouble
            out.str("0x")
            out.str(java.lang.Long.toHexString(java.lang.Double.doubleToRawLongBits(d)))
          case Type.Half =>
            out.str("0xH"); out.str(f"${bits & 0xffff}%04X")
          case _ =>
            out.str("0xR"); out.str(f"${bits & 0xffff}%04X")
        }
      case _: Constant.Null             => out.str("null")
      case _: Constant.Undef            => out.str("undef")
      case _: Constant.Poison           => out.str("poison")
      case _: Constant.ZeroInitializer  => out.str("zeroinitializer")
      case Constant.Aggregate(t, elems) =>
        val brackets = types(t) match {
          case _: Type.ArrayOf                         => ArrayBrackets
          case _: Type.VectorOf                        => VectorBrackets
          case Type.Struct(_, true)                    => PackedStructBrackets
          case _: Type.Named if types.bodyOf(t).packed => PackedStructBrackets
          case _                                       => StructBrackets
        }
        out.str(brackets._1)
        values(elems, typed = true)
        out.str(brackets._2)
      case Constant.DataArray(_, bytes) =>
        out.str("c\"")
        var i = 0
        while (i < bytes.length) {
          bytes(i) & 0xff match {
            case '\\'                                   => out.str("\\\\")
            case c if c < 0x20 || c == '"' || c >= 0x7f =>
              val hex = Integer.toHexString(c)
              out.char('\\')
              if (hex.length < 2) out.char('0')
              out.str(hex)
            case c => out.char(c.toChar)
          }
          i += 1
        }
        out.char('"')
      case Constant.Expr(op, t, operands, flags, src) =>
        op match {
          case ExprOp.Cast(c) =>
            out.str(c.name)
            out.str(" (")
            typedValue(operands(0))
            out.str(" to ")
            ty(t)
            out.char(')')
          case ExprOp.Binary(b) =>
            out.str(b.name)
            intFlags(flags)
            out.str(" (")
            values(operands, typed = true)
            out.char(')')
          case ExprOp.GetElementPtr =>
            out.str("getelementptr ")
            gepFlags(flags)
            out.char('(')
            ty(src)
            out.str(", ")
            values(operands, typed = true)
            out.char(')')
        }
      case c: Constant.InlineAsm =>
        out.str("asm ")
        if (c.sideEffect) out.str("sideeffect ")
        if (c.alignStack) out.str("alignstack ")
        if (c.intelDialect) out.str("inteldialect ")
        out.quoted(c.asm)
        out.str(", ")
        out.quoted(c.constraints)
    }

    private def intFlags(flags: InstFlags): Unit = {
      if (flags.contains(InstFlags.NUW)) out.str(" nuw")
      if (flags.contains(InstFlags.NSW)) out.str(" nsw")
      if (flags.contains(InstFlags.Exact)) out.str(" exact")
      if (flags.contains(InstFlags.Disjoint)) out.str(" disjoint")
      if (flags.contains(InstFlags.NNeg)) out.str(" nneg")
      if (flags.contains(InstFlags.SameSign)) out.str(" samesign")
    }

    private def fastMath(flags: InstFlags): Unit =
      if (flags.contains(InstFlags.Fast)) out.str(" fast")
      else {
        if (flags.contains(InstFlags.Reassoc)) out.str(" reassoc")
        if (flags.contains(InstFlags.NoNaNs)) out.str(" nnan")
        if (flags.contains(InstFlags.NoInfs)) out.str(" ninf")
        if (flags.contains(InstFlags.NoSignedZeros)) out.str(" nsz")
        if (flags.contains(InstFlags.AllowReciprocal)) out.str(" arcp")
        if (flags.contains(InstFlags.AllowContract)) out.str(" contract")
        if (flags.contains(InstFlags.ApproxFunc)) out.str(" afn")
      }

    private def gepFlags(flags: InstFlags): Unit = {
      if (flags.contains(InstFlags.Inbounds)) out.str("inbounds ")
      else if (flags.contains(InstFlags.GepNUSW)) out.str("nusw ")
      if (flags.contains(InstFlags.GepNUW)) out.str("nuw ")
    }

    private def atomic(ordering: AtomicOrdering, scope: SyncScope): Unit = {
      if (scope != SyncScope.System) {
        out.str(" syncscope("); out.quoted(scope.name); out.char(')')
      }
      out.char(' ')
      out.str(ordering.name)
    }

    private def align(a: Alignment): Unit =
      if (a.isSpecified) { out.str(", align "); out.int(a.bytes) }

    private def callee(fnTy: TypeId, callee: Value, attrs: AttributeListId, cc: CallingConv): Unit = {
      val al = m.attributes(attrs)
      if (cc != CallingConv.C) callConv(cc)
      attrSet(al.ret, leadingSpace = false, trailingSpace = true)
      val f = types.functionType(fnTy)
      if (f.varargs) ty(fnTy) else ty(f.ret)
      out.char(' ')
      value(callee)
    }

    private def args(args: Values, attrs: AttributeListId): Unit = {
      val al = m.attributes(attrs)
      out.char('(')
      var i = 0
      while (i < args.length) {
        if (i > 0) out.str(", ")
        val a = args(i)
        if (a.isMetadata) typedValue(a)
        else {
          ty(typeOf(a))
          attrSet(al.param(i), leadingSpace = true, trailingSpace = false)
          out.char(' ')
          value(a)
        }
        i += 1
      }
      out.char(')')
      attrSet(al.fn, leadingSpace = true, trailingSpace = false)
    }

    private def indices(is: Array[Int]): Unit = {
      var i = 0
      while (i < is.length) { out.str(", "); out.int(is(i)); i += 1 }
    }

    def inst(inst: Inst): Unit = inst match {
      case Inst.Binary(op, lhs, rhs, flags) =>
        out.str(op.name)
        if (op.isFloat) fastMath(flags) else intFlags(flags)
        out.char(' ')
        typedValue(lhs)
        out.str(", ")
        value(rhs)
      case Inst.FNeg(v, flags) =>
        out.str("fneg"); fastMath(flags); out.char(' '); typedValue(v)
      case Inst.Cast(op, v, to, flags) =>
        out.str(op.name)
        intFlags(flags)
        out.char(' ')
        typedValue(v)
        out.str(" to ")
        ty(to)
      case Inst.ICmp(pred, lhs, rhs, flags) =>
        out.str("icmp")
        intFlags(flags)
        out.char(' ')
        out.str(pred.name)
        out.char(' ')
        typedValue(lhs)
        out.str(", ")
        value(rhs)
      case Inst.FCmp(pred, lhs, rhs, flags) =>
        out.str("fcmp")
        fastMath(flags)
        out.char(' ')
        out.str(pred.name)
        out.char(' ')
        typedValue(lhs)
        out.str(", ")
        value(rhs)
      case Inst.Select(c, t, f, flags) =>
        out.str("select")
        fastMath(flags)
        out.char(' ')
        typedValue(c); out.str(", "); typedValue(t); out.str(", ");
        typedValue(f)
      case Inst.ExtractValue(agg, is) =>
        out.str("extractvalue "); typedValue(agg); indices(is)
      case Inst.InsertValue(agg, v, is) =>
        out.str("insertvalue "); typedValue(agg); out.str(", "); typedValue(v);
        indices(is)
      case Inst.ExtractElement(vec, idx) =>
        out.str("extractelement "); typedValue(vec); out.str(", ");
        typedValue(idx)
      case Inst.InsertElement(vec, v, idx) =>
        out.str("insertelement ")
        typedValue(vec); out.str(", "); typedValue(v); out.str(", ");
        typedValue(idx)
      case Inst.ShuffleVector(a, b, mask) =>
        out.str("shufflevector "); typedValue(a); out.str(", "); typedValue(b)
        out.str(", <"); out.int(mask.length); out.str(" x i32> <")
        var i = 0
        while (i < mask.length) {
          if (i > 0) out.str(", ")
          out.str("i32 ")
          if (mask(i) == Inst.ShuffleVector.PoisonElement) out.str("poison")
          else out.int(mask(i))
          i += 1
        }
        out.char('>')
      case Inst.Alloca(t, count, a, as) =>
        out.str("alloca ")
        ty(t)
        if (!count.isNone) { out.str(", "); typedValue(count) }
        align(a)
        if (!as.isDefault) {
          out.str(", addrspace("); out.int(as.number); out.char(')')
        }
      case Inst.Load(t, ptr, a, volatile, ordering, scope) =>
        out.str("load ")
        if (ordering != AtomicOrdering.NotAtomic) out.str("atomic ")
        if (volatile) out.str("volatile ")
        ty(t)
        out.str(", ")
        typedValue(ptr)
        if (ordering != AtomicOrdering.NotAtomic) atomic(ordering, scope)
        align(a)
      case Inst.Store(v, ptr, a, volatile, ordering, scope) =>
        out.str("store ")
        if (ordering != AtomicOrdering.NotAtomic) out.str("atomic ")
        if (volatile) out.str("volatile ")
        typedValue(v)
        out.str(", ")
        typedValue(ptr)
        if (ordering != AtomicOrdering.NotAtomic) atomic(ordering, scope)
        align(a)
      case Inst.Fence(ordering, scope) =>
        out.str("fence")
        atomic(ordering, scope)
      case Inst.CmpXchg(ptr, cmp, nv, a, volatile, weak, success, failure, scope) =>
        out.str("cmpxchg ")
        if (weak) out.str("weak ")
        if (volatile) out.str("volatile ")
        typedValue(ptr); out.str(", "); typedValue(cmp); out.str(", ");
        typedValue(nv)
        atomic(success, scope)
        out.char(' ')
        out.str(failure.name)
        align(a)
      case Inst.AtomicRMW(op, ptr, v, a, volatile, ordering, scope) =>
        out.str("atomicrmw ")
        if (volatile) out.str("volatile ")
        out.str(op.name)
        out.char(' ')
        typedValue(ptr); out.str(", "); typedValue(v)
        atomic(ordering, scope)
        align(a)
      case Inst.GetElementPtr(src, base, is, flags) =>
        out.str("getelementptr ")
        gepFlags(flags)
        ty(src)
        out.str(", ")
        typedValue(base)
        var i = 0
        while (i < is.length) { out.str(", "); typedValue(is(i)); i += 1 }
      case Inst.Phi(t, vs, from, flags) =>
        out.str("phi")
        fastMath(flags)
        out.char(' ')
        ty(t)
        out.char(' ')
        var i = 0
        while (i < vs.length) {
          if (i > 0) out.str(", ")
          out.char('[')
          value(vs(i))
          out.str(", %")
          blockLabel(from(i))
          out.char(']')
          i += 1
        }
      case Inst.Call(fnTy, fn, as, cc, attrs, tail, flags) =>
        if (tail != TailCallKind.None) { out.str(tail.name); out.char(' ') }
        out.str("call")
        fastMath(flags)
        out.char(' ')
        callee(fnTy, fn, attrs, cc)
        args(as, attrs)
      case Inst.Invoke(fnTy, fn, as, cc, attrs, normal, unwind) =>
        out.str("invoke ")
        callee(fnTy, fn, attrs, cc)
        args(as, attrs)
        out.str(" to ")
        blockRef(normal)
        out.str(" unwind ")
        blockRef(unwind)
      case Inst.LandingPad(t, cleanup, clauses, filters) =>
        out.str("landingpad ")
        ty(t)
        if (cleanup) out.str(" cleanup")
        var i = 0
        while (i < clauses.length) {
          out.str(if (filters(i)) " filter " else " catch ")
          typedValue(clauses(i))
          i += 1
        }
      case Inst.CatchSwitch(parent, handlers, unwind) =>
        out.str("catchswitch within ")
        if (parent.isNone) out.str("none") else value(parent)
        out.str(" [")
        var i = 0
        while (i < handlers.length) {
          if (i > 0) out.str(", ")
          blockRef(handlers(i))
          i += 1
        }
        out.str("] unwind ")
        if (unwind.isNone) out.str("to caller") else blockRef(unwind)
      case Inst.CatchPad(cs, as) =>
        out.str("catchpad within ")
        value(cs)
        out.str(" [")
        values(as, typed = true)
        out.char(']')
      case Inst.CleanupPad(parent, as) =>
        out.str("cleanuppad within ")
        if (parent.isNone) out.str("none") else value(parent)
        out.str(" [")
        values(as, typed = true)
        out.char(']')
      case Inst.CatchRet(pad, to) =>
        out.str("catchret from "); value(pad); out.str(" to "); blockRef(to)
      case Inst.CleanupRet(pad, unwind) =>
        out.str("cleanupret from ")
        value(pad)
        out.str(" unwind ")
        if (unwind.isNone) out.str("to caller") else blockRef(unwind)
      case Inst.Resume(v) =>
        out.str("resume "); typedValue(v)
      case Inst.VAArg(list, t) =>
        out.str("va_arg "); typedValue(list); out.str(", "); ty(t)
      case Inst.Freeze(v) =>
        out.str("freeze "); typedValue(v)
      case Inst.Ret(v) =>
        if (v.isNone) out.str("ret void")
        else { out.str("ret "); typedValue(v) }
      case Inst.Branch(to) =>
        out.str("br "); blockRef(to)
      case Inst.CondBranch(c, t, f) =>
        out.str("br "); typedValue(c); out.str(", "); blockRef(t);
        out.str(", "); blockRef(f)
      case Inst.Switch(c, default, cases, targets) =>
        out.str("switch ")
        typedValue(c)
        out.str(", ")
        blockRef(default)
        out.str(" [")
        var i = 0
        while (i < cases.length) {
          out.str("\n    ")
          typedValue(cases(i))
          out.str(", ")
          blockRef(targets(i))
          i += 1
        }
        out.str("\n  ]")
      case Inst.Unreachable => out.str("unreachable")
    }

    // Metadata

    private def node(r: MetadataRef): MetadataNode =
      if (r.isLocal) body.metadata.node(r.index) else m.moduleNode(r)

    private def slotOf(r: MetadataRef): Int =
      if (r.isLocal) body.metadata.slot(r.index) else m.moduleSlot(r)

    /** A node where it is used: its number, or the node itself if inline. */
    private def metadataOperand(r: MetadataRef): Unit =
      if (r.isNone) out.str("null")
      else
        node(r) match {
          case n @ (_: MetadataNode.Str | _: MetadataNode.ConstAsMD | _: MetadataNode.LocalAsMD) =>
            inlineMetadata(n)
          case t @ MetadataNode.Tuple(_, true) => metadataNodeText(t)
          case _                               => out.char('!'); out.int(slotOf(r))
        }

    def metadata(m: Module): Unit = {
      val order = m.metadataOrder
      var i = 0
      while (i < order.length) {
        val e = new MetadataOrderEntry(order(i))
        val owner = e.owner
        val index = e.index
        val b = if (owner.isModule) null else m.bodies(owner.functionOrdinal)
        if ((b ne null) && (b ne body)) startBody(b)
        body = b
        out.char('\n')
        e.kind match {
          case MetadataOrderEntry.Kind.Node =>
            val part = if (owner.isModule) m.metadata else body.metadata
            out.char('!')
            out.int(part.slot(index))
            out.str(" = ")
            if (part.isDistinct(index)) out.str("distinct ")
            metadataNodeText(part.node(index))
          case MetadataOrderEntry.Kind.DebugLoc =>
            out.char('!')
            out.int(body.locSlot(index))
            out.str(" = !DILocation(line: ")
            out.long(body.locLine(index))
            out.str(", column: ")
            out.long(body.locColumn(index))
            out.str(", scope: ")
            metadataOperand(MetadataRef(body.locScope(index)))
            val inlinedAt = MetadataRef(body.locInlinedAt(index))
            if (inlinedAt.isDefined) {
              out.str(", inlinedAt: "); metadataOperand(inlinedAt)
            }
            out.char(')')
          case _ =>
            val (name, refs) = m.namedMetadata(index)
            out.char('!')
            out.str(name)
            out.str(" = !{")
            var k = 0
            while (k < refs.length) {
              if (k > 0) out.str(", ")
              metadataOperand(refs(k))
              k += 1
            }
            out.char('}')
        }
        i += 1
      }
      body = null
    }

    // Fields of specialized nodes
    private var firstField = true
    private def open(name: String): Unit = {
      out.char('!'); out.str(name); out.char('(')
      firstField = true
    }
    private def field(name: String): Unit = {
      if (!firstField) out.str(", ")
      out.str(name)
      out.str(": ")
      firstField = false
    }
    private def strField(name: String, v: String): Unit =
      if (v != null) { field(name); out.quoted(v) }
    private def longField(name: String, v: Long): Unit =
      if (v != MetadataNode.Absent) { field(name); out.long(v) }
    private def refField(name: String, r: MetadataRef): Unit =
      if (r.isDefined) { field(name); metadataOperand(r) }
    private def flagsField(name: String, flags: DIFlags): Unit =
      if (!flags.isEmpty) {
        field(name)
        val sb = new java.lang.StringBuilder
        DIFlags.show(flags, sb)
        out.str(sb.toString)
      }

    private def metadataNodeText(n: MetadataNode): Unit = n match {
      case MetadataNode.Tuple(elems, _) =>
        out.str("!{")
        var i = 0
        while (i < elems.length) {
          if (i > 0) out.str(", ")
          metadataOperand(elems(i))
          i += 1
        }
        out.char('}')
      case MetadataNode.DIExpression(ops) =>
        out.str("!DIExpression(")
        var i = 0
        while (i < ops.length) {
          if (i > 0) out.str(", ")
          out.str(DIExpressionOps.name(ops(i)))
          i += 1
        }
        out.char(')')
      case MetadataNode.DIFile(filename, directory) =>
        open("DIFile")
        strField("filename", filename)
        strField("directory", directory)
        out.char(')')
      case cu: MetadataNode.DICompileUnit =>
        open("DICompileUnit")
        refField("file", cu.file)
        strField("producer", cu.producer)
        field("isOptimized"); out.str(if (cu.isOptimized) "true" else "false")
        field("emissionKind"); out.str(DW.emissionKindName(cu.emissionKind))
        field("language"); out.str(DW.languageName(cu.language))
        out.char(')')
      case sp: MetadataNode.DISubprogram =>
        open("DISubprogram")
        strField("name", sp.name)
        strField("linkageName", sp.linkageName)
        refField("scope", sp.scope)
        refField("file", sp.file)
        longField("line", sp.line)
        longField("scopeLine", sp.scopeLine)
        refField("type", sp.tpe)
        refField("unit", sp.unit)
        flagsField("flags", sp.flags)
        if (!sp.spFlags.isEmpty) {
          field("spFlags")
          val sb = new java.lang.StringBuilder
          DISPFlags.show(sp.spFlags, sb)
          out.str(sb.toString)
        }
        refField("retainedNodes", sp.retainedNodes)
        out.char(')')
      case lb: MetadataNode.DILexicalBlock =>
        open("DILexicalBlock")
        refField("scope", lb.scope)
        refField("file", lb.file)
        longField("line", lb.line)
        longField("column", lb.column)
        out.char(')')
      case loc: MetadataNode.DILocation =>
        open("DILocation")
        longField("line", loc.line)
        longField("column", loc.column)
        refField("scope", loc.scope)
        refField("inlinedAt", loc.inlinedAt)
        out.char(')')
      case v: MetadataNode.DILocalVariable =>
        open("DILocalVariable")
        strField("name", v.name)
        longField("arg", v.arg)
        refField("scope", v.scope)
        refField("file", v.file)
        longField("line", v.line)
        refField("type", v.tpe)
        flagsField("flags", v.flags)
        out.char(')')
      case b: MetadataNode.DIBasicType =>
        open("DIBasicType")
        strField("name", b.name)
        longField("size", b.size)
        longField("align", b.align)
        field("encoding"); out.str(DW.encodingName(b.encoding))
        out.char(')')
      case d: MetadataNode.DIDerivedType =>
        open("DIDerivedType")
        field("tag"); out.str(DW.tagName(d.tag))
        strField("name", d.name)
        refField("scope", d.scope)
        refField("file", d.file)
        longField("line", d.line)
        refField("baseType", d.baseType)
        longField("size", d.size)
        longField("offset", d.offset)
        flagsField("flags", d.flags)
        refField("extraData", d.extraData)
        out.char(')')
      case c: MetadataNode.DICompositeType =>
        open("DICompositeType")
        field("tag"); out.str(DW.tagName(c.tag))
        strField("name", c.name)
        strField("identifier", c.identifier)
        refField("scope", c.scope)
        refField("file", c.file)
        longField("line", c.line)
        longField("size", c.size)
        refField("elements", c.elements)
        flagsField("flags", c.flags)
        refField("baseType", c.baseType)
        refField("dataLocation", c.dataLocation)
        out.char(')')
      case s: MetadataNode.DISubroutineType =>
        open("DISubroutineType")
        refField("types", s.types)
        out.char(')')
      case s: MetadataNode.DISubrange =>
        open("DISubrange")
        longField("count", s.count)
        longField("lowerBound", s.lowerBound)
        out.char(')')
      case _: MetadataNode.Str | _: MetadataNode.ConstAsMD | _: MetadataNode.LocalAsMD =>
        inlineMetadata(n)
    }

    /** A string or a value as metadata, written where it is used */
    private def inlineMetadata(n: MetadataNode): Unit = n match {
      case MetadataNode.Str(s)       => out.char('!'); out.quoted(s)
      case MetadataNode.ConstAsMD(v) => typedValue(v)
      case MetadataNode.LocalAsMD(l) =>
        ty(body.localType(l)); out.char(' '); local(l)
      case other => throw new IllegalStateException(other.toString)
    }
  }
}
