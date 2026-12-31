package scala.scalanative
package interflow

import java.util.Arrays

import scalanative.codegen.{Lower, RuntimeTypeInformation}
import scalanative.linker._

private[interflow] trait Intrinsics { self: Interflow =>

  val arrayApplyIntrinsics = Lower.arrayApply.values.toSet[nir.Global]
  val arrayUpdateIntrinsics = Lower.arrayUpdate.values.toSet[nir.Global]
  val arrayLengthIntrinsic = Lower.arrayLength
  val arrayIntrinsics =
    arrayApplyIntrinsics ++ arrayUpdateIntrinsics + arrayLengthIntrinsic

  private val boxIntrinsicType = Lower.BoxTo.collect {
    case (tpe, nir.Global.Member(nir.Global.Top(className), method)) =>
      val nir.Sig.Method(methodName, _, _) = method.unmangled: @unchecked
      ((className, methodName), tpe)
  }
  private val unboxIntrinsicType = Lower.UnboxTo.collect {
    case (tpe, nir.Global.Member(nir.Global.Top(className), method)) =>
      val nir.Sig.Method(methodName, _, _) = method.unmangled: @unchecked
      ((className, methodName), tpe)
  }

  private val Object = nir.Global.Top("java.lang.Object")
  private val Class = nir.Global.Top("java.lang.Class")
  private val Integer = nir.Global.Top("java.lang.Integer$")
  private val Math = nir.Global.Top("java.lang.Math$")

  /** `BoxesRunTime.equals` (the method of the module or its static forwarder),
   *  yields the matching `equals2`
   */
  private object BoxesRunTimeEquals {
    private val owners =
      Set("scala.runtime.BoxesRunTime", "scala.runtime.BoxesRunTime$")
    private val types = Seq(nir.Rt.Object, nir.Rt.Object, nir.Type.Bool)
    def unapply(name: nir.Global.Member): Option[nir.Global.Member] =
      name match {
        case nir.Global.Member(owner @ nir.Global.Top(id), sig)
            if owners.contains(id) =>
          sig.unmangled match {
            case nir.Sig.Method("equals", `types`, scope) =>
              Some(owner.member(nir.Sig.Method("equals2", types, scope)))
            case _ =>
              None
          }
        case _ =>
          None
      }
  }

  /** `ClassTag.apply(Class)` */
  private object ClassTagApply {
    private val module = nir.Global.Top("scala.reflect.ClassTag$")
    def unapply(name: nir.Global.Member): Option[nir.Global.Top] =
      name match {
        case nir.Global.Member(`module`, sig) =>
          sig.unmangled match {
            case nir.Sig.Method("apply", Seq(nir.Rt.Class, _), _) =>
              Some(module)
            case _ => None
          }
        case _ => None
      }
  }

  /** Getter of the predefined `ClassTag`, by primitive class */
  private val primitiveClassTags: Map[nir.Global.Top, String] = {
    val prefix = "scala.scalanative.runtime.Primitive"
    nir.Rt.PrimitiveTypes.collect {
      case cls if cls.id.startsWith(prefix) => cls -> cls.id.stripPrefix(prefix)
    }.toMap
  }

  /** The class of a reference known to be non-null and of an exact type */
  private object KnownClass {
    def unapply(value: nir.Val)(implicit state: State): Option[nir.Global] =
      value match {
        case VirtualRef(_, cls, _) => Some(cls.name)
        case _                     =>
          val ty = value match {
            case InstanceRef(ty) => ty
            case _               => value.ty
          }
          ty match {
            case refty: nir.Type.RefKind
                if refty.isExact && !refty.isNullable =>
              Some(refty.className)
            case _ => None
          }
      }
  }

  def intrinsic(
      ty: nir.Type.Function,
      name: nir.Global.Member,
      rawArgs: Seq[nir.Val]
  )(implicit
      state: State,
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Option[nir.Val] = {
    def emit(args: Seq[nir.Val]) =
      state.emit(
        nir.Op.Call(
          ty,
          nir.Val.Global(name, nir.Type.Ptr),
          args.map(state.materialize(_))
        )
      )

    name match {
      // Read from the object header, lowered with the null guard of a
      // receiver that may be null
      case nir.Global.Member(Object, nir.Rt.GetClassSig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(KnownClass(cls)) =>
            Some(nir.Val.Global(cls, nir.Rt.Class))
          case Seq(value) if value.ty.isInstanceOf[nir.Type.RefKind] =>
            val obj = state.materialize(value)
            val load = nir.Op.Call(ty, Lower.ObjectRtti, Seq(obj))
            Some(state.emit(load, idempotent = true))
          case Seq(_) =>
            None
          case _ =>
            Some(emit(args))
        }
      // Inlined bodies carry the class tests of their type switches: fold them
      // for an argument of known class, which then need not be materialized
      case Lower.ObjectRttiName =>
        rawArgs.map(eval) match {
          case Seq(KnownClass(cls)) => Some(nir.Val.Global(cls, nir.Rt.Class))
          case _                    => None
        }
      case Lower.ObjectHasRttiName =>
        rawArgs.map(eval) match {
          case Seq(KnownClass(cls), nir.Val.Global(rtti, nir.Rt.Class)) =>
            Some(nir.Val.Bool(cls == rtti))
          case _ => None
        }
      case nir.Global.Member(Class, nir.Rt.IsArraySig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(nir.Val.Global(clsName: nir.Global.Top, ty))
              if ty == nir.Rt.Class =>
            Some(nir.Val.Bool(nir.Type.isArray(clsName)))
          case _ =>
            None
        }
      case nir.Global.Member(Class, nir.Rt.IsAssignableFromSig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(
                nir.Val.Global(ScopeRef(linfo), lty),
                nir.Val.Global(ScopeRef(rinfo), rty)
              ) if lty == nir.Rt.Class && rty == nir.Rt.Class =>
            val isAssignable = linfo match {
              case cls: Class if cls.name != nir.Rt.BlobArray.name =>
                cls.arrayElement.fold(rinfo.is(linfo)) { lelem =>
                  Sub.isArray(
                    nir.Type.Ref(rinfo.name, exact = true),
                    nir.Type.Array(lelem)
                  )
                }
              case _ => rinfo.is(linfo)
            }
            Some(nir.Val.Bool(isAssignable))
          case _ =>
            None
        }
      case nir.Global.Member(Class, nir.Rt.GetNameSig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(nir.Val.Global(name: nir.Global.Top, nir.Rt.Class)) =>
            Some(eval(nir.Val.String(RuntimeTypeInformation.javaName(name))))
          case _ =>
            None
        }
      case nir.Global.Member(Integer, nir.Rt.BitCountSig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(_, nir.Val.Int(v)) =>
            Some(nir.Val.Int(java.lang.Integer.bitCount(v)))
          case _ =>
            None
        }
      case nir.Global.Member(Integer, nir.Rt.ReverseBytesSig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(_, nir.Val.Int(v)) =>
            Some(nir.Val.Int(java.lang.Integer.reverseBytes(v)))
          case _ =>
            None
        }
      case nir.Global.Member(Integer, nir.Rt.NumberOfLeadingZerosSig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(_, nir.Val.Int(v)) =>
            Some(nir.Val.Int(java.lang.Integer.numberOfLeadingZeros(v)))
          case _ =>
            None
        }
      case nir.Global.Member(Math, nir.Rt.CosSig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(_, nir.Val.Double(v)) =>
            Some(nir.Val.Double(java.lang.Math.cos(v)))
          case _ =>
            None
        }
      case nir.Global.Member(Math, nir.Rt.SinSig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(_, nir.Val.Double(v)) =>
            Some(nir.Val.Double(java.lang.Math.sin(v)))
          case _ =>
            None
        }
      case nir.Global.Member(Math, nir.Rt.PowSig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(_, nir.Val.Double(v1), nir.Val.Double(v2)) =>
            Some(nir.Val.Double(java.lang.Math.pow(v1, v2)))
          case _ =>
            None
        }
      case nir.Global.Member(Math, nir.Rt.SqrtSig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(_, nir.Val.Double(v)) =>
            Some(nir.Val.Double(java.lang.Math.sqrt(v)))
          case _ =>
            None
        }
      case nir.Global.Member(Math, nir.Rt.MaxSig) =>
        val args = rawArgs.map(eval)
        args match {
          case Seq(_, nir.Val.Double(v1), nir.Val.Double(v2)) =>
            Some(nir.Val.Double(java.lang.Math.max(v1, v2)))
          case _ =>
            None
        }
      // BoxesRunTime.equals(x, y) is `(x eq y) || equals2(x, y)`. A box of a
      // primitive that was not allocated yet has no identity to be tested,
      // and if it would end up as the same (cached) instance as the other
      // argument, equals2 compares their values with the same result.
      // Skipping the identity test spares the allocation of the box.
      case BoxesRunTimeEquals(equals2) if hasOriginal(equals2) =>
        rawArgs.map(eval).takeRight(2) match {
          // The same box, also when it holds a NaN
          case Seq(nir.Val.Virtual(l), nir.Val.Virtual(r)) if l == r =>
            Some(nir.Val.True)
          case Seq(UnboxedArg(_, _), _) | Seq(_, UnboxedArg(_, _)) =>
            Some(
              eval(
                nir.Op.Call(ty, nir.Val.Global(equals2, nir.Type.Ptr), rawArgs)
              )
            )
          case _ =>
            None
        }
      case _ if arrayApplyIntrinsics.contains(name) =>
        val Seq(arr, idx) = rawArgs
        val nir.Type.Function(_, elemty) = ty
        Some(eval(nir.Op.Arrayload(elemty, arr, idx)))
      case _ if arrayUpdateIntrinsics.contains(name) =>
        val Seq(arr, idx, value) = rawArgs
        val nir.Type.Function(Seq(_, _, elemty), _) = ty: @unchecked
        Some(eval(nir.Op.Arraystore(elemty, arr, idx, value)))
      case _ if name == arrayLengthIntrinsic =>
        val Seq(arr) = rawArgs
        Some(eval(nir.Op.Arraylength(arr)))
      case nir.Global.Member(nir.Rt.Runtime.name, nir.Rt.FromRawPtrSig) =>
        val Seq(_, value) = rawArgs
        Some(eval(nir.Op.Box(nir.Rt.BoxedPtr, value)))
      case nir.Global.Member(nir.Rt.Runtime.name, nir.Rt.ToRawPtrSig) =>
        val Seq(_, value) = rawArgs
        Some(eval(nir.Op.Unbox(nir.Rt.BoxedPtr, value)))
      // ClassTag(classOf[<primitive>]) => ClassTag.<Primitive>
      case ClassTagApply(module) =>
        val Seq(self, cls) = rawArgs
        for {
          id <- eval(cls) match {
            case nir.Val.ClassOf(name: nir.Global.Top) =>
              primitiveClassTags.get(name)
            case _ => None
          }
          getter <- analysis
            .infos(module)
            .asInstanceOf[Class]
            .members
            .collectFirst {
              case meth: Method if (meth.name.sig.unmangled match {
                    case nir.Sig.Method(`id`, Seq(_), _) => true
                    case _                               => false
                  }) && hasOriginal(meth.name) =>
                meth
            }
        } yield eval(
          nir.Op.Call(
            getter.ty,
            nir.Val.Global(getter.name, nir.Type.Ptr),
            Seq(self)
          )
        )
      case nir.Global.Member(nir.Global.Top(className), method) =>
        method.unmangled match {
          case nir.Sig.Method(methodName, _, _) =>
            // Lower.BoxTo and Lower.UnboxTo maps use the companion object name,
            // but java static methods on the class are also present
            // and we need to handle them.
            val isCompanionObject = className.last == '$'
            val companionObjectName = if (isCompanionObject) {
              className
            } else {
              className + '$'
            }

            boxIntrinsicType
              .get((companionObjectName, methodName))
              .map(tpe => eval(nir.Op.Box(tpe, rawArgs.last)))
              .orElse(
                unboxIntrinsicType
                  .get((companionObjectName, methodName))
                  .map(tpe => eval(nir.Op.Unbox(tpe, rawArgs.last)))
              )
          case _ => None
        }
    }
  }

  /* Methods that return a copy of an array, with the same class. Extracts the
   * index of the array argument.
   */
  object ArrayCopy {
    private val ArraysModule = nir.Global.Top("java.util.Arrays$")
    private val Refs = nir.Type.Array(nir.Rt.Object)
    private val CopyOf =
      nir.Sig.Method("copyOf", Seq(Refs, nir.Type.Int, Refs))
    private val CopyOfRange =
      nir.Sig.Method("copyOfRange", Seq(Refs, nir.Type.Int, nir.Type.Int, Refs))

    def unapply(name: nir.Global): Option[Int] = name match {
      case nir.Global.Member(owner, sig) if owner == nir.Rt.ObjectArray.name =>
        sig.unmangled match {
          case nir.Sig.Method("clone", _, _) => Some(0)
          case _                             => None
        }
      case nir.Global.Member(ArraysModule, sig) =>
        val unmangled = sig.unmangled
        if (unmangled == CopyOf || unmangled == CopyOfRange) Some(1)
        else None
      case _ => None
    }
  }
}
