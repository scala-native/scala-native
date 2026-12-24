// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import scala.collection.mutable

import scala.scalanative.codegen.llvm.ir.{BitcodeCodes => Code}

import Checks.fail

/** A kind of attribute: its name in text, its code in bitcode (`Attribute::AttributeKind` in `LLVMBitCodes.h`) and the
 *  first LLVM version that knows it, 15 for those older readers know too.
 *
 *  The kinds are hand-written for now, only those code generation uses or is about to use. The table is laid out so
 *  that it can be generated from `LLVMBitCodes.h` and `Attributes.td` instead.
 */
private[scalanative] final class AttributeKind private (
    val name: String,
    val code: Int,
    val form: AttributeKind.Form,
    val since: Int
) {
  override def toString: String = name
}
private[scalanative] object AttributeKind {

  /** What an attribute of the kind carries: nothing, an integer or a type */
  type Form = scala.Int
  object Form {
    final val Enum = 0
    final val Int = 1
    final val Type = 2
  }

  private val byCode = mutable.LongMap.empty[AttributeKind]
  private def kind(name: String, code: Int, form: Form, since: Int = 15) = {
    val k = new AttributeKind(name, code, form, since)
    assert(!byCode.contains(code), s"duplicate attribute code $code")
    byCode(code) = k
    k
  }

  val Align = kind("align", Code.AttributeKind.Align, Form.Int)
  val AlwaysInline = kind("alwaysinline", Code.AttributeKind.AlwaysInline, Form.Enum)
  val ByVal = kind("byval", Code.AttributeKind.ByVal, Form.Type)
  val InlineHint = kind("inlinehint", Code.AttributeKind.InlineHint, Form.Enum)
  val InReg = kind("inreg", Code.AttributeKind.InReg, Form.Enum)
  val MinSize = kind("minsize", Code.AttributeKind.MinSize, Form.Enum)
  val Naked = kind("naked", Code.AttributeKind.Naked, Form.Enum)
  val NoAlias = kind("noalias", Code.AttributeKind.NoAlias, Form.Enum)
  val NoCapture = kind("nocapture", Code.AttributeKind.NoCapture, Form.Enum)
  val NoInline = kind("noinline", Code.AttributeKind.NoInline, Form.Enum)
  val NoReturn = kind("noreturn", Code.AttributeKind.NoReturn, Form.Enum)
  val NoUnwind = kind("nounwind", Code.AttributeKind.NoUnwind, Form.Enum)
  val OptimizeForSize = kind("optsize", Code.AttributeKind.OptimizeForSize, Form.Enum)
  val ReadNone = kind("readnone", Code.AttributeKind.ReadNone, Form.Enum)
  val ReadOnly = kind("readonly", Code.AttributeKind.ReadOnly, Form.Enum)
  val Returned = kind("returned", Code.AttributeKind.Returned, Form.Enum)
  val SExt = kind("signext", Code.AttributeKind.SExt, Form.Enum)
  val SanitizeAddress = kind("sanitize_address", Code.AttributeKind.SanitizeAddress, Form.Enum)
  val StructRet = kind("sret", Code.AttributeKind.StructRet, Form.Type)
  val UWTable = kind("uwtable", Code.AttributeKind.UWTable, Form.Int)
  val ZExt = kind("zeroext", Code.AttributeKind.ZExt, Form.Enum)
  val Cold = kind("cold", Code.AttributeKind.Cold, Form.Enum)
  val OptimizeNone = kind("optnone", Code.AttributeKind.OptimizeNone, Form.Enum)
  val NonNull = kind("nonnull", Code.AttributeKind.NonNull, Form.Enum)
  val Dereferenceable = kind("dereferenceable", Code.AttributeKind.Dereferenceable, Form.Int)
  val DereferenceableOrNull = kind("dereferenceable_or_null", Code.AttributeKind.DereferenceableOrNull, Form.Int)
  val WriteOnly = kind("writeonly", Code.AttributeKind.WriteOnly, Form.Enum)
  val WillReturn = kind("willreturn", Code.AttributeKind.WillReturn, Form.Enum)
  val NoFree = kind("nofree", Code.AttributeKind.NoFree, Form.Enum)
  val NoSync = kind("nosync", Code.AttributeKind.NoSync, Form.Enum)
  val NoUndef = kind("noundef", Code.AttributeKind.NoUndef, Form.Enum)
  val MustProgress = kind("mustprogress", Code.AttributeKind.MustProgress, Form.Enum)
  val Hot = kind("hot", Code.AttributeKind.Hot, Form.Enum)
  val ElementType = kind("elementtype", Code.AttributeKind.ElementType, Form.Type)
  val AllocAlign = kind("allocalign", Code.AttributeKind.AllocAlign, Form.Enum)
  val AllocatedPointer = kind("allocptr", Code.AttributeKind.AllocatedPointer, Form.Enum)
  val AllocKind = kind("allockind", Code.AttributeKind.AllocKind, Form.Int)
  // Bitcode only, LLVM 16+ reads it as `memory(inaccessiblemem: readwrite)`
  val InaccessibleMemOnly = kind("inaccessiblememonly", Code.AttributeKind.InaccessibleMemOnly, Form.Enum)
  val Memory = kind("memory", Code.AttributeKind.Memory, Form.Int, since = 16)
}

/** An attribute of a function, of its result or of a parameter. */
private[scalanative] sealed trait Attribute
private[scalanative] object Attribute {
  final case class Enum(kind: AttributeKind) extends Attribute {
    if (kind.form != AttributeKind.Form.Enum) fail(s"$kind takes an argument")
  }
  final case class IntAttr(kind: AttributeKind, value: Long) extends Attribute {
    if (kind.form != AttributeKind.Form.Int) fail(s"$kind takes no integer")
  }
  final case class TypeAttr(kind: AttributeKind, ty: TypeId) extends Attribute {
    if (kind.form != AttributeKind.Form.Type) fail(s"$kind takes no type")
  }

  /** A string attribute, `"key"="value"`, or `"key"` if the value is empty. */
  final case class Str(key: String, value: String) extends Attribute
}

/** The attributes of a function, of its result and of each parameter, as sets of [[AttributeTable]], in the order they
 *  were given.
 */
private[scalanative] final class AttributeList(
    val fn: AttributeSetId,
    val ret: AttributeSetId,
    /** The raw [[AttributeSetId]]s of the parameters */
    val params: Array[Int]
) {

  /** The set of parameter `i`, empty if none. */
  def param(i: Int): AttributeSetId =
    if (i < params.length) AttributeSetId(params(i)) else AttributeSetId.Empty
}

/** The attribute sets and lists of a module, each stored once: attribute groups in bitcode. */
private[scalanative] final class AttributeTable {
  private val sets = mutable.ArrayBuffer[Array[Attribute]](Array.empty)
  private var probeAttrs: Seq[Attribute] = null
  private val setHashSet = new IdHashSet(64) {
    protected def hashOf(id: Int): Int = hashAttrs(sets(id))
    protected def matchesProbe(id: Int): Boolean = {
      val existing = sets(id)
      val n = probeAttrs.length
      if (existing.length != n) false
      else {
        var i = 0
        while (i < n && existing(i) == probeAttrs(i)) i += 1
        i == n
      }
    }
  }
  setHashSet.add(hashAttrs(Array.empty[Attribute]), 0)

  private def hashAttrs(attrs: Seq[Attribute]): Int = {
    var h = Hash.Seed
    var i = 0
    val n = attrs.length
    while (i < n) {
      h = Hash.mix(h, attrs(i).hashCode())
      i += 1
    }
    h
  }

  private val lists =
    mutable.ArrayBuffer[AttributeList](new AttributeList(AttributeSetId.Empty, AttributeSetId.Empty, Array.empty))
  private var probeFn, probeRet = AttributeSetId.Empty
  private var probeParams: Array[Int] = null
  private var probeCount = 0
  private val listSet = new IdHashSet(64) {
    protected def hashOf(id: Int): Int = {
      val l = lists(id)
      hash(l.fn, l.ret, l.params, l.params.length)
    }
    protected def matchesProbe(id: Int): Boolean = {
      val l = lists(id)
      l.fn == probeFn && l.ret == probeRet && l.params.length == probeCount && {
        var i = 0
        while (i < probeCount && l.params(i) == probeParams(i)) i += 1
        i == probeCount
      }
    }
  }
  listSet.add(hash(AttributeSetId.Empty, AttributeSetId.Empty, Array.empty, 0), 0)

  private def hash(fn: AttributeSetId, ret: AttributeSetId, params: Array[Int], count: Int): Int = {
    Hash.ints(Hash.mix(Hash.mix(Hash.Seed, fn.raw), ret.raw), params, count)
  }

  /** The set of the attributes, in this order. */
  def set(attrs: Attribute*): AttributeSetId =
    if (attrs.isEmpty) AttributeSetId.Empty
    else {
      probeAttrs = attrs
      val h = hashAttrs(attrs)
      val found = setHashSet.find(h)
      probeAttrs = null
      if (found >= 0) AttributeSetId(found)
      else {
        val id = sets.size
        sets += attrs.toArray
        setHashSet.add(h, id)
        AttributeSetId(id)
      }
    }

  def attributes(set: AttributeSetId): Array[Attribute] = sets(set.raw)

  /** The list of the sets of the function, its result and its first `count` parameters, from `params`, which is not
   *  kept. Trailing empty parameter sets are dropped.
   */
  def list(fn: AttributeSetId, ret: AttributeSetId, params: Array[Int], count: Int): AttributeListId = {
    var n = count
    while (n > 0 && params(n - 1) == AttributeSetId.Empty.raw) n -= 1
    probeFn = fn
    probeRet = ret
    probeParams = params
    probeCount = n
    val h = hash(fn, ret, params, n)
    val found = listSet.find(h)
    probeParams = null
    if (found >= 0) AttributeListId(found)
    else {
      val id = lists.size
      lists += new AttributeList(fn, ret, java.util.Arrays.copyOf(params, n))
      listSet.add(h, id)
      AttributeListId(id)
    }
  }

  def list(
      fn: AttributeSetId = AttributeSetId.Empty,
      ret: AttributeSetId = AttributeSetId.Empty,
      params: Seq[AttributeSetId] = Nil
  ): AttributeListId = {
    val a = params.map(_.raw).toArray
    list(fn, ret, a, a.length)
  }

  def apply(id: AttributeListId): AttributeList = lists(id.raw)

  // For a bitcode writer: every set is an attribute group, every list a list of groups
  def setCount: Int = sets.size
  def listCount: Int = lists.size
}
