package scala.scalanative
package nscplugin

import dotty.tools.dotc.ast.tpd._
import dotty.tools.dotc.core
import scala.language.implicitConversions

import scala.scalanative.util.ScopedVar

import core.Contexts._
import core.Flags._
import core.StdNames._
import core.Symbols._

object GenReflectiveInstantisation {
  object nirSymbols {
    val Tuple2Name = nir.Global.Top("scala.Tuple2")
    val Tuple2Ref = nir.Type.Ref(Tuple2Name)

    // Functions registered in scala.scalanative.reflect.Reflect
    val ModuleLoader = nir.LambdaDescriptor.function(arity = 0)
    val ClassInstantiator = nir.LambdaDescriptor.function(arity = 1)
  }
}

trait GenReflectiveInstantisation(using Context) {
  self: NirCodeGen =>
  import GenReflectiveInstantisation._
  import positionsConversions.given

  def genReflectiveInstantiation(td: TypeDef): Unit = {
    val sym = td.symbol.asClass
    val enableReflectiveInstantiation =
      sym.baseClasses
        .exists(
          _.hasAnnotation(defnNir.EnableReflectiveInstantiationAnnotationClass)
        )

    if (enableReflectiveInstantiation) {
      ScopedVar.scoped(
        curClassSym := sym,
        curFresh := nir.Fresh(),
        curScopeId := nir.ScopeId.TopLevel,
        curUnwindHandler := None,
        curMethodThis := None
      ) {
        registerReflectiveInstantiation(td)
      }
    }
  }

  private def registerReflectiveInstantiation(td: TypeDef): Unit = {
    given nir.SourcePosition = td.span
    val sym: Symbol = curClassSym
    val owner = genTypeName(sym)
    val name = owner.member(nir.Sig.Clinit)

    val staticInitBody =
      if (curClassSym.get.is(flag = Module, butNot = Lifted))
        Some(registerModuleClass(td))
      else if (sym.is(Module))
        None // see: https://github.com/scala-js/scala-js/issues/3228
      else if (sym.is(Lifted) && !sym.originalOwner.isClass)
        None // see: https://github.com/scala-js/scala-js/issues/3227
      else Some(registerNormalClass(td))

    staticInitBody
      .filter(_.nonEmpty)
      .foreach { body =>
        generatedDefns += new nir.Defn.Define(
          nir.Attrs.None,
          name,
          nir.Type.Function(Seq.empty[nir.Type], nir.Type.Unit),
          body
        )
      }
  }

  private def registerModuleClass(
      td: TypeDef
  ): Seq[nir.Inst] = {
    val fqSymId = curClassSym.get.fullName.mangledString
    val fqSymName = nir.Global.Top(fqSymId)
    val fqcnArg = nir.Val.String(fqSymId)
    val runtimeClassArg = nir.Val.ClassOf(fqSymName)

    given nir.SourcePosition = td.span

    withFreshExprBuffer { buf ?=>

      buf.label(curFresh(), Seq.empty)
      val loadModuleFunArg = genModuleLoader(fqSymName)
      buf.genApplyModuleMethod(
        defnNir.ReflectModule,
        defnNir.Reflect_registerLoadableModuleClass,
        Seq(fqcnArg, runtimeClassArg, loadModuleFunArg).map(ValTree(_)(td.span))
      )
      buf.ret(nir.Val.Unit)
      buf.toSeq
    }
  }

  private def registerNormalClass(
      td: TypeDef
  ): Seq[nir.Inst] = {
    given nir.SourcePosition = td.span

    val fqSymId = curClassSym.get.fullName.mangledString
    val fqSymName = nir.Global.Top(fqSymId)
    val fqcnArg = nir.Val.String(fqSymId)
    val runtimeClassArg = nir.Val.ClassOf(fqSymName)

    // Collect public constructors.
    val ctors =
      if (curClassSym.get.isOneOf(AbstractOrTrait)) Nil
      else
        curClassSym.get.info
          .member(nme.CONSTRUCTOR)
          .alternatives
          .collect {
            case denot if denot.asSymDenotation.isPublic =>
              denot.asSymDenotation.underlyingSymbol
          }

    if (ctors.isEmpty) Nil
    else
      withFreshExprBuffer { buf ?=>
        buf.label(curFresh(), Seq.empty)
        val instantiateClassFunArg = genClassConstructorsInfo(fqSymName, ctors)
        buf.genApplyModuleMethod(
          defnNir.ReflectModule,
          defnNir.Reflect_registerInstantiatableClass,
          Seq(fqcnArg, runtimeClassArg, instantiateClassFunArg)
            .map(ValTree(_)(td.span))
        )
        buf.ret(nir.Val.Unit)
        buf.toSeq
      }
  }

  /** Creates a function calling a new static method of the current class. The
   *  method gets the parameters of the function, `genBody` emits what follows
   *  its entry label and returns the result.
   */
  private def genFunction(desc: nir.LambdaDescriptor)(
      genBody: ExprBuffer ?=> Seq[nir.Val] => nir.Val
  )(using pos: nir.SourcePosition, buf: ExprBuffer): nir.Val = {
    val implName =
      desc.implName(genTypeName(curClassSym), curClassFresh.get.apply())
    generatedDefns += new nir.Defn.Define(
      nir.Attrs.None,
      implName,
      desc.implType,
      // Needs a fresh ExprBuffer, since it is a different scope.
      withFreshExprBuffer { buf ?=>
        val params = desc.samParamTypes.map(nir.Val.Local(curFresh(), _))
        buf.label(curFresh(), params)
        buf.ret(genBody(params))
        buf.toSeq
      }
    )
    buf.lambda(
      desc,
      nir.Val.Global(implName, nir.Type.Ptr),
      Nil,
      unwind(using curFresh)
    )
  }

  // Allocate and construct an object, using the provided ExprBuffer.
  private def allocAndConstruct(
      name: nir.Global.Top,
      argTypes: Seq[nir.Type],
      args: Seq[nir.Val]
  )(using pos: nir.SourcePosition, buf: ExprBuffer): nir.Val = {
    val alloc = buf.classalloc(name, unwind(using curFresh))
    buf.call(
      nir.Type.Function(nir.Type.Ref(name) +: argTypes, nir.Type.Unit),
      nir.Val.Global(name.member(nir.Sig.Ctor(argTypes)), nir.Type.Ptr),
      alloc +: args,
      unwind(using curFresh)
    )
    alloc
  }

  // Function0[Any] which loads the module
  private def genModuleLoader(
      fqSymName: nir.Global.Top
  )(using nir.SourcePosition, ExprBuffer): nir.Val = {
    val enclosingClass = curClassSym.get.originalOwner
    genFunction(nirSymbols.ModuleLoader) { buf ?=> _ =>
      if (enclosingClass.exists && !enclosingClass.is(ModuleClass))
        nir.Val.Null
      else buf.module(fqSymName, unwind(using curFresh))
    }
  }

  // Create a new Tuple2 and initialise it with the provided values.
  private def createTuple(arg1: nir.Val, arg2: nir.Val)(using
      nir.SourcePosition,
      ExprBuffer
  ): nir.Val = {
    allocAndConstruct(
      nirSymbols.Tuple2Name,
      Seq(nir.Rt.Object, nir.Rt.Object),
      Seq(arg1, arg2)
    )
  }

  private def genClassConstructorsInfo(
      fqSymName: nir.Global.Top,
      ctors: Seq[Symbol]
  )(using pos: nir.SourcePosition, buf: ExprBuffer): nir.Val = {
    // Constructors info is an array of Tuple2 (tpes, inst), where:
    // - tpes is an array with the runtime classes of the constructor arguments.
    // - inst is a function, which accepts an array with tpes and returns a new
    //   instance of the class.
    val ctorsInfo = buf.arrayalloc(
      nirSymbols.Tuple2Ref,
      nir.Val.Int(ctors.length),
      unwind(using curFresh)
    )

    // For each (public) constructor C, generate a lambda responsible for
    // initialising and returning an instance of the class, using C.
    for ((ctor, ctorIdx) <- ctors.zipWithIndex) {
      val ctorSig = genMethodSig(ctor)
      given nir.SourcePosition = ctor.span

      // The function accepts an array of arguments, instantiates the class by
      // forwarding the arguments to C, and returns the instance.
      val instantiator = genFunction(nirSymbols.ClassInstantiator) {
        buf ?=> params =>
          val argsArg = buf.as(
            nir.Type.Array(nir.Rt.Object),
            params.head,
            unwind(using curFresh)
          )

          // Extract and cast arguments to proper types.
          val argsVals =
            for (arg, argIdx) <- ctorSig.args.tail.zipWithIndex
            yield {
              val elem =
                buf.arrayload(
                  nir.Rt.Object,
                  argsArg,
                  nir.Val.Int(argIdx),
                  unwind(using curFresh)
                )
              // If the expected argument type can be boxed (i.e. is a primitive
              // type), then we need to unbox it before passing it to C.
              nir.Type.box.get(arg) match {
                case Some(bt) => buf.unbox(bt, elem, unwind(using curFresh))
                case None     => buf.as(arg, elem, unwind(using curFresh))
              }
            }

          // Allocate a new instance and call constructor
          allocAndConstruct(fqSymName, ctorSig.args.tail, argsVals)
      }

      // Create the current constructor's info. We need:
      // - an array with the runtime classes of the ctor parameters.
      // - the instantiator function created above (instantiator).
      val rtClasses = buf.arrayalloc(
        nir.Rt.Class,
        nir.Val.Int(ctorSig.args.tail.length),
        unwind(using curFresh)
      )
      for ((arg, argIdx) <- ctorSig.args.tail.zipWithIndex) {
        // Store the runtime class in the array.
        buf.arraystore(
          nir.Rt.Class,
          rtClasses,
          nir.Val.Int(argIdx),
          nir.Val.ClassOf(nir.Type.parameterClassType(arg)),
          unwind(using curFresh)
        )
      }

      // Allocate a tuple to store the current constructor's info
      val to = createTuple(rtClasses, instantiator)

      buf.arraystore(
        nirSymbols.Tuple2Ref,
        ctorsInfo,
        nir.Val.Int(ctorIdx),
        to,
        unwind(using curFresh)
      )
    }
    ctorsInfo
  }

}
