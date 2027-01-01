package scala.scalanative
package nscplugin

import dotty.tools.dotc.ast.tpd._
import dotty.tools.dotc.core
import scala.language.implicitConversions

import scala.scalanative.nscplugin.CompilerCompat.SymUtils.*
import scala.scalanative.nscplugin.CompilerCompat.SymbolExtensions.*
import scalanative.util.unreachable

import core.Contexts._
import core.Flags._
import core.StdNames._
import core.Symbols._

trait NirGenName(using Context) {
  self: NirCodeGen =>

  def genName(sym: Symbol): nir.Global =
    if (sym.isType) genTypeName(sym)
    else if (sym.is(Method)) genMethodName(sym)
    else genFieldName(sym)

  private lazy val ObjectTypeSyms =
    Seq(defn.ObjectClass, defn.AnyClass, defn.AnyRefAlias)
  def genTypeName(sym: Symbol): nir.Global.Top = {
    val sym1 =
      if (sym.isAllOf(ModuleClass | JavaDefined) && sym.linkedClass.exists)
        sym.linkedClass
      else sym

    if (ObjectTypeSyms.contains(sym1)) nir.Rt.Object.name.top
    else {
      val id = {
        val fullName = sym1.javaClassName
        NirGenName.MappedNames.getOrElse(fullName, fullName)
      }
      nir.Global.Top(id)
    }
  }

  def genLocalName(sym: Symbol): String = sym.javaSimpleName

  def genModuleName(sym: Symbol): nir.Global.Top = {
    val typeName = genTypeName(sym)
    if (typeName.id.endsWith("$")) typeName
    else nir.Global.Top(typeName.id + "$")
  }

  /** The name of the field of a `var`, given it or its getter. */
  def genMutableFieldName(sym: Symbol): nir.Global.Member = {
    val owner =
      if (sym.isScalaStatic) genModuleName(sym.owner)
      else genTypeName(sym.owner)
    owner.member(nir.Sig.Field(nativeIdOf(sym), nir.Sig.Scope.Public))
  }

  def genFieldName(sym: Symbol): nir.Global.Member = {
    val owner =
      if (sym.isScalaStatic) genModuleName(sym.owner)
      else genTypeName(sym.owner)
    val id = nativeIdOf(sym)
    val scope = {
      /* Variables are internally private, but with public setter/getter.
       * Removing this check would cause problems with reachability
       */
      if (sym.is(Private) && !sym.is(Mutable))
        nir.Sig.Scope.Private(owner)
      else nir.Sig.Scope.Public
    }

    owner.member {
      if (sym.isExtern) nir.Sig.Extern(id)
      else nir.Sig.Field(id, scope)
    }
  }

  def genMethodName(sym: Symbol): nir.Global.Member = {
    def owner = genTypeName(sym.owner)
    def id = nativeIdOf(sym)
    def scope =
      if (sym.is(Private))
        if (sym.isStaticMethod) nir.Sig.Scope.PrivateStatic(owner)
        else nir.Sig.Scope.Private(owner)
      else if (sym.isStaticMethod) nir.Sig.Scope.PublicStatic
      else nir.Sig.Scope.Public

    lazy val params = sym.info.paramInfoss.flatten

    if (sym == defn.`String_+`) genMethodName(defnNir.String_concat)
    else if (sym.isExtern) owner.member(genExternSigImpl(sym, id))
    else if (sym.isClassConstructor)
      owner.member(nir.Sig.Ctor(params.map(genType(_))))
    else if (sym.isStaticConstructor) owner.member(nir.Sig.Clinit)
    else if (sym.name == nme.TRAIT_CONSTRUCTOR)
      owner.member(nir.Sig.Method(id, Seq(nir.Type.Unit), scope))
    else
      val paramTypes = params.map(genType(_))
      val retType = genType(sym.info.resultType)
      val name = nameWithVectors(id, params, paramTypes)
      owner.member(nir.Sig.Method(name, paramTypes :+ retType, scope))
  }

  /** Types of vectors are the same in NIR for signed and unsigned lanes, and
   *  for masks. The names of methods have to differ instead, otherwise one
   *  could overwrite or override the other.
   */
  private def nameWithVectors(
      id: String,
      params: List[core.Types.Type],
      types: List[nir.Type]
  ): String =
    if (!types.exists(_.isInstanceOf[nir.Type.Vector])) id
    else
      id + SimdOps.nameSuffix(
        params
          .map(_.widenDealias.typeSymbol)
          .filter(defnNir.RawSimdTypes.contains)
          .map(_.name.mangledString)
      )

  def genExternSig(sym: Symbol): nir.Sig.Extern =
    genExternSigImpl(sym, nativeIdOf(sym))

  private def genExternSigImpl(sym: Symbol, id: String) =
    if sym.isSetter then
      val id = nativeIdOf(sym.getter)
      nir.Sig.Extern(id)
    else nir.Sig.Extern(id)

  def genStaticMemberName(
      sym: Symbol,
      explicitOwner: Symbol
  ): nir.Global.Member = {
    val owner = {
      // Use explicit owner in case if forwarder target was defined in the trait/interface
      // or was abstract. `sym.owner` would always point to original owner, even if it also defined
      // in the super class. This is important, becouse (on the JVM) static methods are resolved at
      // compile time and do never use dynamic method dispatch, however it is possible to shadow
      // static method in the parent class by defining static method with the same name in the child.
      // Methods defined as static inside module cannot have static forwarders
      // Make sure to use refer to their original owner
      val ownerSym =
        explicitOwner
          .filter(_.isSubClass(sym.owner))
          .orElse(sym.owner)
      val typeName = genTypeName(ownerSym)
      val ownerIsScalaModule = ownerSym.is(Module, butNot = JavaDefined)
      def haveNoForwarders = sym.isOneOf(ExcludedForwarder, butNot = Enum)
      if (ownerIsScalaModule && haveNoForwarders) typeName
      else nir.Global.Top(typeName.id.stripSuffix("$"))
    }
    val id = nativeIdOf(sym)
    val scope =
      if (sym.is(Private)) nir.Sig.Scope.PrivateStatic(owner)
      else nir.Sig.Scope.PublicStatic

    val params = sym.info.paramInfoss.flatten
    val paramTypes = params.map(genType(_))
    val retType = genType(sym.info.resultType)

    val name = nameWithVectors(id, params, paramTypes)
    val sig = nir.Sig.Method(name, paramTypes :+ retType, scope)
    owner.member(sig)
  }

  private def nativeIdOf(sym: Symbol): String = {
    sym
      .getAnnotation(defnNir.NameClass)
      .flatMap(_.argumentConstantString(0))
      .getOrElse {
        val name = sym.javaSimpleName
        val id: String =
          // Don't use encoded names for externs
          // LLVM intrinisc methods are using dots
          if (sym.isExtern) sym.name.decode.toString
          else if (sym.isField) name
          else if (sym.is(Method))
            val isScalaHashOrEquals = name.startsWith("__scala_")
            if (sym.owner == defnNir.NObjectClass || isScalaHashOrEquals)
              name.substring(2) // strip the __
            else name
          else scalanative.util.unreachable

        /*
         * Double-quoted identifiers are not allowed in CLang.
         * We're replacing them with Unicode to allow distinction between x / `x` and `"x"`.
         * It follows Scala JVM naming convention.
         */
        id.replace("\"", "$u0022")
      }
  }
}

object NirGenName {
  private val MappedNames = Map(
    "scala.scalanative.runtime._Class" -> "java.lang.Class",
    "scala.scalanative.runtime._Object" -> "java.lang.Object",
    "java.lang._Cloneable" -> "java.lang.Cloneable",
    "java.lang._Comparable" -> "java.lang.Comparable",
    "java.lang._Enum" -> "java.lang.Enum",
    "java.lang._NullPointerException" -> "java.lang.NullPointerException",
    "java.lang._String" -> "java.lang.String",
    "java.lang.invoke._VarHandle" -> "java.lang.invoke.VarHandle",
    "java.lang.invoke._VarHandle$AccessMode" -> "java.lang.invoke.VarHandle$AccessMode",
    "java.lang.annotation._Retention" -> "java.lang.annotation.Retention",
    "java.io._Serializable" -> "java.io.Serializable",
    "scala.Nothing" -> "scala.runtime.Nothing$",
    "scala.Null" -> "scala.runtime.Null$"
  ).flatMap {
    case classEntry @ (nativeName, javaName) =>
      List(
        classEntry,
        (nativeName + "$", javaName + "$")
      )
  }
}
