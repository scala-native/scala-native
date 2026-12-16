// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import scala.collection.mutable

import Checks.fail

/** A kind of attribute: its name in text, its code in bitcode (`Attribute::AttributeKind` in `LLVMBitCodes.h`) and the
 *  first LLVM version that knows it.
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
  private def kind(name: String, code: Int, form: Form, since: Int = 17) = {
    val k = new AttributeKind(name, code, form, since)
    assert(!byCode.contains(code), s"duplicate attribute code $code")
    byCode(code) = k
    k
  }

  val Align = kind("align", 1, Form.Int)
  val AlwaysInline = kind("alwaysinline", 2, Form.Enum)
  val ByVal = kind("byval", 3, Form.Type)
  val InlineHint = kind("inlinehint", 4, Form.Enum)
  val InReg = kind("inreg", 5, Form.Enum)
  val MinSize = kind("minsize", 6, Form.Enum)
  val Naked = kind("naked", 7, Form.Enum)
  val NoAlias = kind("noalias", 9, Form.Enum)
  val NoCapture = kind("nocapture", 11, Form.Enum)
  val NoInline = kind("noinline", 14, Form.Enum)
  val NoReturn = kind("noreturn", 17, Form.Enum)
  val NoUnwind = kind("nounwind", 18, Form.Enum)
  val OptimizeForSize = kind("optsize", 19, Form.Enum)
  val ReadNone = kind("readnone", 20, Form.Enum)
  val ReadOnly = kind("readonly", 21, Form.Enum)
  val Returned = kind("returned", 22, Form.Enum)
  val SExt = kind("signext", 24, Form.Enum)
  val StructRet = kind("sret", 29, Form.Type)
  val UWTable = kind("uwtable", 33, Form.Int)
  val ZExt = kind("zeroext", 34, Form.Enum)
  val Cold = kind("cold", 36, Form.Enum)
  val OptimizeNone = kind("optnone", 37, Form.Enum)
  val NonNull = kind("nonnull", 39, Form.Enum)
  val Dereferenceable = kind("dereferenceable", 41, Form.Int)
  val DereferenceableOrNull = kind("dereferenceable_or_null", 42, Form.Int)
  val WriteOnly = kind("writeonly", 52, Form.Enum)
  val WillReturn = kind("willreturn", 61, Form.Enum)
  val NoFree = kind("nofree", 62, Form.Enum)
  val NoSync = kind("nosync", 63, Form.Enum)
  val NoUndef = kind("noundef", 68, Form.Enum)
  val MustProgress = kind("mustprogress", 70, Form.Enum)
  val Hot = kind("hot", 72, Form.Enum)
  val ElementType = kind("elementtype", 77, Form.Type)
  val AllocAlign = kind("allocalign", 80, Form.Enum)
  val AllocatedPointer = kind("allocptr", 81, Form.Enum)
  val AllocKind = kind("allockind", 82, Form.Int)
  val Memory = kind("memory", 86, Form.Int)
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
  private val setIds =
    new java.util.HashMap[java.util.List[Attribute], Integer]()
  setIds.put(java.util.Collections.emptyList(), 0)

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
      val key = java.util.Arrays.asList(attrs: _*)
      val known = setIds.get(key)
      if (known != null) AttributeSetId(known.intValue())
      else {
        val id = sets.size
        sets += attrs.toArray
        setIds.put(key, id)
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
