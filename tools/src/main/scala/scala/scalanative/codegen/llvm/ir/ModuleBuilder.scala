// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import scala.collection.mutable

import Checks.fail

/** Builds a [[Module]]: interns types, constants, attributes and metadata, creates globals and the builders of function
 *  bodies. `finish` freezes it.
 *
 *  Globals are created by name, so a global can be referred to before it is defined. Text writes the entities in the
 *  order they are [[place]]d.
 */
private[scalanative] final class ModuleBuilder(val triple: String = null) extends ModuleView {
  val types = new TypeTable
  val constants = new ConstTable(types)
  val attributes = new AttributeTable
  val names = new NameTable
  private[ir] val numbering = new MetadataNumbering

  /** The module's metadata */
  val metadata = new MetadataBuilder(numbering, null, MetadataOwner.Module)

  private val globals = mutable.ArrayBuffer.empty[Global]
  private val globalIds = new java.util.HashMap[String, Integer]()
  private val comdats = mutable.ArrayBuffer.empty[Comdat]
  private val comdatNames = mutable.HashSet.empty[String]
  private val placedComdats = mutable.BitSet.empty
  private val entities = new IntBuf(1024)
  private val placedGlobals = mutable.BitSet.empty
  private val bodies = mutable.ArrayBuffer.empty[FunctionBody]
  private var building: FunctionBuilder = null
  private val namedMetadata = mutable.ArrayBuffer.empty[(String, MetadataRefs)]
  private var finished = false

  private[ir] val scratch = new FunctionScratch

  // Constants used by the function being built: the ordinal of the last
  // function that used each constant
  private[ir] var constStamps = new Array[Int](1024)

  def global(id: GlobalId): Global = globals(id.raw)
  def name(part: Int): String = names(part)
  def wholeName(index: Int): String = names.wholeName(index)
  def comdat(id: ComdatId): Comdat = comdats(id.raw)
  def moduleNode(r: MetadataRef): MetadataNode = metadata(r)
  def moduleSlot(r: MetadataRef): Int = metadata.slot(r)

  /** Drops the instructions of the function `id`, once written. */
  def dropCode(id: GlobalId): Unit = globals(id.raw) match {
    case f: Global.Function if !f.isDeclaration =>
      val stripped = f.body.withoutCode
      bodies(f.body.ordinal) = stripped
      globals(id.raw) = f.copy(body = stripped)
    case other => fail(s"${other.name} has no body")
  }

  /** The global `name`, [[GlobalId.None]] if not created. */
  def find(name: String): GlobalId = {
    val i = globalIds.get(name)
    if (i == null) GlobalId.None else GlobalId(i.intValue())
  }

  private def isDeclaration(g: Global): Boolean = g match {
    case v: Global.Variable => v.init.isNone
    case f: Global.Function => f.isDeclaration
    case _: Global.Alias    => false
  }

  /** Defines the declared global `id` as an alias of `aliasee`. */
  def defineAlias(id: GlobalId, valueType: TypeId, aliasee: Value, attrs: GlobalAttrs): Unit = {
    val g = globals(id.raw)
    if (!isDeclaration(g)) fail(s"${g.name} is already defined")
    checkConstant(aliasee)
    replace(id, Global.Alias(g.name, valueType, aliasee, attrs))
  }

  /** Replaces the declaration `id` by `g`, a declaration of the same name. */
  def redeclare(id: GlobalId, g: Global): Unit = {
    if (!isDeclaration(globals(id.raw))) fail(s"${g.name} is already defined")
    if (!isDeclaration(g)) fail(s"${g.name}: a declaration expected")
    g match {
      case f: Global.Function =>
        require(types.isFunction(f.valueType))
        if (!f.personality.isNone) checkConstant(f.personality)
      case _ => ()
    }
    replace(id, g)
  }

  private def create(g: Global): GlobalId = {
    checkOpen()
    if (globalIds.containsKey(g.name))
      fail(s"global ${g.name} already exists")
    val id = globals.size
    globals += g
    globalIds.put(g.name, id)
    GlobalId(id)
  }

  private def replace(id: GlobalId, g: Global): Unit = {
    checkOpen()
    require(globals(id.raw).name == g.name)
    globals(id.raw) = g
  }

  /** A global variable without an initializer: a declaration until [[setInitializer]]. */
  def variable(
      name: String,
      valueType: TypeId,
      isConstant: Boolean,
      attrs: GlobalAttrs = GlobalAttrs.default
  ): GlobalId = {
    require(types.isFirstClass(valueType) && valueType != types.metadata && valueType != types.token)
    create(Global.Variable(name, valueType, isConstant, Value.None, attrs))
  }

  /** A global variable defined as `init`, a constant or a global. */
  def variable(name: String, isConstant: Boolean, init: Value, attrs: GlobalAttrs): GlobalId = {
    val id = variable(name, typeOfConstant(init), isConstant, attrs)
    setInitializer(id, init)
    id
  }

  def setInitializer(id: GlobalId, init: Value): Unit = globals(id.raw) match {
    case v: Global.Variable =>
      if (!v.init.isNone) fail(s"${v.name} is already defined")
      checkConstant(init)
      if (typeOfConstant(init) != v.valueType)
        fail(s"initializer of ${v.name}: ${types.show(typeOfConstant(init))}, expected ${types.show(v.valueType)}")
      replace(id, v.copy(init = init))
    case other =>
      throw new IllegalArgumentException(s"${other.name} is not a variable")
  }

  /** A function, a declaration until [[define]]d. */
  def function(
      name: String,
      fnType: TypeId,
      attributeList: AttributeListId = AttributeListId.Empty,
      attrs: GlobalAttrs = GlobalAttrs.default,
      callingConv: CallingConv = CallingConv.C,
      personality: Value = Value.None
  ): GlobalId = {
    if (!types.isFunction(fnType))
      fail(s"$name: ${types.show(fnType)} is not a function type")
    if (!personality.isNone) checkConstant(personality)
    create(Global.Function(name, fnType, callingConv, attributeList, personality, MetadataRef.None, attrs, null))
  }

  def comdat(name: String, kind: ComdatKind = ComdatKind.Any): ComdatId = {
    checkOpen()
    if (!comdatNames.add(name)) fail(s"comdat $name already exists")
    comdats += Comdat(name, kind)
    ComdatId(comdats.size - 1)
  }

  /** The builder of the body of the function `id`, a declaration so far. Its parameters get the names given. Only one
   *  body is built at a time.
   */
  def define(id: GlobalId, paramNames: Names = Names.empty): FunctionBuilder = {
    checkOpen()
    if (building != null) fail("another function is being built")
    val f = globals(id.raw) match {
      case f: Global.Function => f
      case other              =>
        throw new IllegalArgumentException(s"${other.name} is not a function")
    }
    if (!f.isDeclaration) fail(s"${f.name} is already defined")
    building = new FunctionBuilder(this, id, types.functionType(f.valueType), bodies.size, paramNames)
    building
  }

  private[ir] def finishBody(id: GlobalId, body: FunctionBody, subprogram: MetadataRef): Unit = {
    val f = globals(id.raw).asInstanceOf[Global.Function]
    replace(id, f.copy(body = body, subprogram = subprogram))
    bodies += body
    building = null
  }

  /** Appends the global to the entities text writes. */
  def place(id: GlobalId): Unit = {
    checkOpen()
    if (!placedGlobals.add(id.raw))
      fail(s"${globals(id.raw).name} already placed")
    entities += Entity.global(id).bits
  }

  /** Appends the definition of a named struct to the entities. */
  def placeType(id: TypeId): Unit = {
    require(types(id).isInstanceOf[Type.Named])
    entities += Entity.namedType(id).bits
  }

  /** Appends the definition of a comdat to the entities. */
  def placeComdat(id: ComdatId): Unit = {
    require(id.raw >= 0 && id.raw < comdats.size)
    if (!placedComdats.add(id.raw)) fail(s"comdat ${comdats(id.raw).name} already placed")
    entities += Entity.comdat(id).bits
  }

  /** `!name = !{...}`, written after the metadata defined so far. */
  def namedMetadata(name: String, elems: MetadataRef*): Unit = {
    checkOpen()
    val refs = MetadataRefs(elems: _*)
    var i = 0
    while (i < refs.length) {
      if (refs(i).isLocal) fail("named metadata refers to function metadata")
      i += 1
    }
    namedMetadata += (name -> refs)
    numbering.defined(MetadataOrderEntry.Kind.Named, MetadataOwner.Module, namedMetadata.size - 1)
  }

  def finish(): Module = {
    checkOpen()
    if (building != null) fail("a function is still being built")
    var i = 0
    while (i < globals.size) {
      if (!placedGlobals.contains(i))
        fail(s"${globals(i).name} is not placed")
      i += 1
    }
    finished = true
    new Module(
      triple,
      types,
      constants,
      attributes,
      names.copy(),
      names.copyWholes(),
      globals.toArray,
      comdats.toArray,
      entities.toArray,
      bodies.toArray,
      metadata.freeze(),
      namedMetadata.toArray,
      numbering.order.toArray
    )
  }

  private def checkOpen(): Unit =
    if (finished) fail("the module is finished")

  /** The type of a constant or global operand. */
  def typeOfConstant(v: Value): TypeId = v.kind match {
    case Value.Kind.Const | Value.Kind.Global => operandType(v)
    case _                                    => throw new IllegalArgumentException(s"$v is not a constant")
  }

  private def checkConstant(v: Value): Unit =
    if (!(v.isConst || v.isGlobal)) fail(s"$v is not a constant")

  // Constants with checked elements

  /** A struct, array or vector of the constants and globals `elems`. */
  def aggregate(ty: TypeId, elems: Values): ConstId = {
    val n = elems.length
    // The type of every element, or of each one
    var elem = TypeId(-1)
    var fields = TypeIds.empty
    types(ty) match {
      case Type.ArrayOf(len, e) =>
        if (len != n) fail(s"${types.show(ty)} has $len elements, not $n")
        elem = e
      case Type.VectorOf(len, e, false) =>
        if (len != n) fail(s"${types.show(ty)} has $len elements, not $n")
        elem = e
      case Type.Struct(fs, _) =>
        fields = fs
      case _: Type.Named if types.bodyOf(ty) != null =>
        fields = types.bodyOf(ty).fields
      case _ =>
        throw new IllegalArgumentException(s"not an aggregate type: ${types.show(ty)}")
    }
    if (elem.raw < 0 && fields.length != n) fail(s"${types.show(ty)} has ${fields.length} fields, not $n")
    var i = 0
    while (i < n) {
      checkElem(elems(i), if (elem.raw >= 0) elem else fields(i))
      i += 1
    }
    constants.aggregate(ty, elems)
  }

  private def checkElem(v: Value, expected: TypeId): Unit = {
    checkConstant(v)
    val t = typeOfConstant(v)
    if (t != expected)
      fail(s"element of type ${types.show(t)}, expected ${types.show(expected)}")
  }

  /** A constant cast expression. */
  def castExpr(op: CastOp, v: Value, to: TypeId): ConstId = {
    checkConstant(v)
    constants.expr(ExprOp.Cast(op), to, Values(v), InstFlags.None, types.void)
  }

  /** A constant binary expression, `add`, `sub` or `xor`. */
  def binExpr(op: BinaryOp, lhs: Value, rhs: Value, flags: InstFlags = InstFlags.None): ConstId = {
    op match {
      case BinaryOp.Add | BinaryOp.Sub | BinaryOp.Xor => ()
      case _                                          => fail(s"${op.name} is no constant expression since LLVM 19")
    }
    checkConstant(lhs)
    checkConstant(rhs)
    val t = typeOfConstant(lhs)
    require(t == typeOfConstant(rhs) && types.isInteger(t))
    constants.expr(ExprOp.Binary(op), t, Values(lhs, rhs), flags, types.void)
  }

  def gepExpr(source: TypeId, base: Value, indices: Values, flags: InstFlags = InstFlags.None): ConstId = {
    checkConstant(base)
    var i = 0
    while (i < indices.length) { checkConstant(indices(i)); i += 1 }
    constants.expr(ExprOp.GetElementPtr, typeOfConstant(base), new Values(base.bits +: indices.raw), flags, source)
  }
}
