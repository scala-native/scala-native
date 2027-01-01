package scala.scalanative
package linker

import scala.annotation.tailrec
import scala.collection.mutable

import scala.scalanative.build._

private[linker] trait LinktimeValueResolver { self: Reach =>

  import LinktimeValueResolver._

  private final val linktimeInfo =
    "scala.scalanative.meta.linktimeinfo"
  private final val contendedPaddingWidth =
    s"$linktimeInfo.contendedPaddingWidth"
  private final val vectorSize = s"$linktimeInfo.target.vectorSize"

  private lazy val linktimeProperties = {
    val conf = config.compilerConfig
    val triple = conf.configuredOrDetectedTriple
    val predefined: NativeConfig.LinktimeProperites = Map(
      s"$linktimeInfo.debugMetadata.enabled" -> conf.sourceLevelDebuggingConfig.enabled,
      s"$linktimeInfo.debugMetadata.generateFunctionSourcePositions" -> conf.sourceLevelDebuggingConfig.generateFunctionSourcePositions,
      s"$linktimeInfo.debugMode" -> (conf.mode == Mode.debug),
      s"$linktimeInfo.releaseMode" -> (conf.mode == Mode.releaseFast || conf.mode == Mode.releaseFull || conf.mode == Mode.releaseSize),
      s"$linktimeInfo.isMultithreadingEnabled" -> conf.multithreadingSupport,
      s"$linktimeInfo.isCompactObjectHeadersEnabled" -> codegen.ClassReference
        .usesCompactHeaders(conf),
      s"$linktimeInfo.isWeakReferenceSupported" -> {
        conf.gc == GC.Immix ||
        conf.gc == GC.Commix ||
        conf.gc == GC.Boehm
      },
      s"$linktimeInfo.isGCMetricsEnabled" -> GarbageCollectorConfig.Settings
        .resolve(conf)
        .values
        .metricsEnabled
        .orElse(GarbageCollectorConfig.Settings.metricsEnabled.default)
        .get,
      s"$linktimeInfo.is32BitPlatform" -> conf.is32BitPlatform,
      s"$linktimeInfo.enabledSanitizer" -> conf.sanitizer
        .map(_.name)
        .getOrElse(""),
      s"$linktimeInfo.isMsys" -> config.targetsMsys,
      s"$linktimeInfo.isCygwin" -> config.targetsCygwin,
      s"$linktimeInfo.runtimeVersion" -> nir.Versions.current,
      s"$linktimeInfo.garbageCollector" -> conf.gc.name,
      s"$linktimeInfo.target.arch" -> triple.arch,
      s"$linktimeInfo.target.vendor" -> triple.vendor,
      s"$linktimeInfo.target.os" -> triple.os,
      s"$linktimeInfo.target.env" -> triple.env,
      contendedPaddingWidth -> 64 // bytes; can be overriten
    )
    NativeConfig.checkLinktimeProperties(predefined)
    predefined ++ conf.linktimeProperties
  }

  private val resolvedValues = mutable.Map.empty[String, LinktimeValue]
  // Values as provided or calculated, before conversion to a declared type
  private val propertyValues = mutable.Map.empty[String, LinktimeValue]
  // Properties whose value in resolvedValues has the type of its first use
  private val typedProperties = mutable.Set.empty[String]
  // Active lookup stack guard against cyclic linktime property definitions
  private val resolvingProperties = mutable.Set.empty[String]

  // required for @scala.scalanative.annotation.align(), always resolve;
  // an invalid width is reported by codegen only when it is used
  try
    resolveLinktimeProperty(contendedPaddingWidth, Some(nir.Type.Int))(
      nir.SourcePosition.NoPosition
    )
  catch {
    case _: LinkingException =>
      resolveLinktimeProperty(contendedPaddingWidth)(
        nir.SourcePosition.NoPosition
      )
  }

  // For compat with 2.13 where mapValues is deprecated
  def resolvedNirValues: mutable.Map[String, nir.Val] = resolvedValues.map {
    case (k, v) => k -> v.nirValue
  }

  protected def resolveLinktimeDefine(
      defn: nir.Defn.Define
  ): nir.Defn.Define = {
    implicit def position: nir.SourcePosition = defn.pos

    def evaluated(): nir.Defn.Define = {
      implicit val fresh = nir.Fresh()
      lazy val buf = {
        val buf = new nir.InstructionBuilder()
        buf += defn.insts.head
        buf
      }

      defn.insts match {
        case Seq(_, nir.Inst.Ret(_)) => defn

        case Seq(
              _: nir.Inst.Label,
              nir.Inst.Let(
                id,
                ReferencedPropertyOp(propertyName, ty),
                nir.Next.None
              ),
              nir.Inst.Ret(nir.Val.Local(retId, _))
            ) if id == retId =>
          val value = resolveLinktimeProperty(propertyName, Some(ty))
          buf.ret(value.nirValue)
          defn.copy(insts = buf.toSeq)

        case _ =>
          val mangledName = nir.Mangle(defn.name)
          val value = resolveLinktimeProperty(mangledName)
          buf.ret(value.nirValue)
          resolvedValues.getOrElseUpdate(mangledName, value)
          defn.copy(insts = buf.toSeq)
      }
    }

    def partiallyEvaluated(): nir.Defn.Define = {
      // Resolve the linktime branches and drop the dead blocks first, so that
      // properties are looked up only in the blocks that are still reachable.
      val resolvedInsts = resolveLinktimeBranches(defn.insts).map {
        case inst @ nir.Inst.Let(
              _,
              ReferencedPropertyOp(propertyName, ty),
              _
            ) =>
          val resolvedVal =
            resolveLinktimeProperty(propertyName, Some(ty)).nirValue
          inst.copy(op = nir.Op.Copy(resolvedVal))(inst.pos, inst.scopeId)
        case inst => inst
      }

      defn.copy(
        attrs = defn.attrs.withIsLinktimeResolved(false),
        insts = resolvedInsts
      )
    }

    def canBeEvaluated: Boolean = {
      val nir.Type.Function(args, retty) = defn.ty
      args.isEmpty &&
        isSupportedLinktimeType(retty) &&
        isInterpretableLinktimeCfg(defn.insts)
    }

    if (defn.attrs.isLinktimeResolved)
      if (canBeEvaluated) evaluated()
      else partiallyEvaluated()
    else defn
  }

  private def resolveLinktimeProperty(
      name: String,
      declaredType: Option[nir.Type] = None
  )(implicit pos: nir.SourcePosition): LinktimeValue = {
    val value =
      propertyValues.getOrElseUpdate(name, lookupLinktimeProperty(name))
    val converted =
      declaredType.fold(value)(convertToDeclaredType(name, value, _))
    if (declaredType.isDefined && typedProperties.add(name))
      resolvedValues(name) = converted
    else resolvedValues.getOrElseUpdate(name, converted)
    converted
  }

  /** Converts String values, e.g. passed from the command line, to the type of
   *  the `@resolvedAtLinktime` member using them.
   */
  private def convertToDeclaredType(
      name: String,
      value: LinktimeValue,
      ty: nir.Type,
      inCondition: Boolean = false
  ): LinktimeValue = value.nirValue match {
    case nir.Val.String(str) =>
      val input = str.trim
      def parse[T](fn: String => T): Option[Any] =
        scala.util.Try(fn(input)).toOption
      val parsed: Option[Any] = ty match {
        case nir.Type.Bool =>
          input.toLowerCase match {
            case "true"  => Some(true)
            case "false" => Some(false)
            case _       => None
          }
        case nir.Type.Char =>
          if (str.length == 1) Some(str.charAt(0)) else None
        // Literal type in a condition can differ from the declared one
        case nir.Type.Float if inCondition =>
          parse(_.toFloat)
        case _: nir.Type.I | nir.Type.Double if inCondition =>
          parse(_.toLong).orElse(parse(_.toDouble))
        case nir.Type.Byte   => parse(_.toByte)
        case nir.Type.Short  => parse(_.toShort)
        case nir.Type.Int    => parse(_.toInt)
        case nir.Type.Long   => parse(_.toLong)
        case nir.Type.Float  => parse(_.toFloat)
        case nir.Type.Double => parse(_.toDouble)
        case _               => return value
      }
      parsed.map(ComparableVal.fromAny(_).asAny).getOrElse {
        throw new LinkingException(
          s"Link-time property `$name` has value `$str` that cannot be converted to ${ty.show}"
        )
      }
    case _ => value
  }

  private def lookupLinktimeProperty(
      propertyName: String
  )(implicit pos: nir.SourcePosition): LinktimeValue = {
    def fromProvidedValue =
      linktimeProperties
        .get(propertyName)
        .map(ComparableVal.fromAny(_).asAny)

    def fromCalculatedValue =
      if (!isMangledMemberName(propertyName)) None
      else
        scala.util
          .Try(nir.Unmangle.unmangleGlobal(propertyName))
          .toOption
          .flatMap(lookup(_, ignoreIfUnavailable = true))
          .collect {
            case defn: nir.Defn.Define
                if defn.attrs.isLinktimeResolved && defn.ty.args.isEmpty =>
              try interpretLinktimeDefn(defn)
              catch {
                case ex: LinkingException => throw ex
                case _: Exception         =>
                  throw new LinkingException(
                    s"Link-time method `$propertyName` cannot be interpreted at linktime"
                  )
              }
          }
          .map(ComparableVal.fromNir)

    // Runs clang, so it is not one of the predefined properties
    def fromTargetFeatures =
      if (propertyName != vectorSize) None
      else Some(ComparableVal.fromAny(TargetFeatures.vectorSize(config)).asAny)

    // Generated by the plugins for `CpuFeatures.has`
    def fromCpuFeature = {
      import nir.TargetFeature.{Checkable, LinktimeProperty}
      LinktimeProperty.unapply(propertyName).map {
        case (property, Checkable(arch, feature, detection)) =>
          val value: Any = property match {
            case LinktimeProperty.Presence =>
              TargetFeatures.presence(arch, feature)(config)
            case property: LinktimeProperty.DetectionProperty =>
              property.valueOf(detection)
          }
          ComparableVal.fromAny(value).asAny
        case (_, feature) =>
          throw new LinkingException(
            s"Presence of the CPU feature `$feature` cannot be checked"
          )
      }
    }

    if (!resolvingProperties.add(propertyName)) {
      throw new LinkingException(
        s"Cyclic link-time property resolution involving `$propertyName`"
      )
    }
    try
      fromProvidedValue
        .orElse(fromTargetFeatures)
        .orElse(fromCpuFeature)
        .orElse(fromCalculatedValue)
        .getOrElse {
          throw new LinkingException(
            s"Link-time property named `$propertyName` not defined in the config"
          )
        }
    finally resolvingProperties.remove(propertyName)
  }

  private def resolveCondition(
      cond: nir.LinktimeCondition
  )(implicit pos: nir.SourcePosition): Boolean = {
    import nir.LinktimeCondition._

    cond match {
      case ComplexCondition(nir.Bin.And, left, right) =>
        resolveCondition(left) && resolveCondition(right)

      case ComplexCondition(nir.Bin.Or, left, right) =>
        resolveCondition(left) || resolveCondition(right)

      case SimpleCondition(name, comparison, condVal) =>
        val resolvedValue = convertToDeclaredType(
          name,
          resolveLinktimeProperty(name),
          condVal.ty,
          inCondition = true
        )

        (ComparableVal.fromNir(condVal), resolvedValue) match {
          case ComparableTuple(ordering, condition, resolved) =>
            val comparsionFn = comparison match {
              case nir.Comp.Ieq | nir.Comp.Feq =>
                ordering.equiv(_, _)
              case nir.Comp.Ine | nir.Comp.Fne =>
                !ordering.equiv(_: Any, _: Any)
              case nir.Comp.Sgt | nir.Comp.Ugt | nir.Comp.Fgt =>
                ordering.gt(_, _)
              case nir.Comp.Sge | nir.Comp.Uge | nir.Comp.Fge =>
                ordering.gteq(_, _)
              case nir.Comp.Slt | nir.Comp.Ult | nir.Comp.Flt =>
                ordering.lt(_, _)
              case nir.Comp.Sle | nir.Comp.Ule | nir.Comp.Fle =>
                ordering.lteq(_, _)
            }

            comparsionFn(resolved.value, condition.value)

          // In case if we cannot get common Ordering that can be used, e.g.: comparison with Null
          case (ComparableVal(condition, _), ComparableVal(resolved, _)) =>
            comparison match {
              case nir.Comp.Ieq | nir.Comp.Feq => resolved == condition
              case nir.Comp.Ine | nir.Comp.Fne => resolved != condition
              case _                           =>
                throw new LinkingException(
                  s"Unsupported link-time comparison $comparison between types ${condVal.ty} and ${resolvedValue.nirValue.ty}"
                )
            }
        }
      case _ =>
        throw new LinkingException(s"Unknown link-time condition: $cond")
    }
  }

  private def resolveLinktimeIf(
      inst: nir.Inst.LinktimeIf
  )(implicit pos: nir.SourcePosition): nir.Inst.Jump = {
    val nir.Inst.LinktimeIf(cond, thenp, elsep) = inst

    val matchesCondition = resolveCondition(cond)
    if (matchesCondition) nir.Inst.Jump(thenp)
    else nir.Inst.Jump(elsep)
  }

  /** Resolves the linktime branches and removes the dead blocks. Only the
   *  selected edge of each branch is followed, so conditions nested in the
   *  excluded blocks are never looked up.
   */
  private def resolveLinktimeBranches(
      insts: Seq[nir.Inst]
  )(implicit pos: nir.SourcePosition): Seq[nir.Inst] = {
    val cfg = nir.ControlFlow.Graph(insts)
    val liveBlocks = nir.LocalMap.empty[Seq[nir.Inst]]
    var todo = List(cfg.entry)

    while (todo.nonEmpty) {
      val block = todo.head
      todo = todo.tail
      if (!liveBlocks.contains(block.id)) {
        block.insts.last match {
          case branch: nir.Inst.LinktimeIf =>
            val jump = resolveLinktimeIf(branch)
            liveBlocks(block.id) = block.insts.init :+ jump
            block.outEdges.foreach { edge =>
              val isExcluded = (edge.next eq branch.thenp) ||
                (edge.next eq branch.elsep)
              if (!isExcluded) todo ::= edge.to
            }
            todo ::= cfg.block(jump.next.id)
          case _ =>
            liveBlocks(block.id) = block.insts
            block.outEdges.foreach(edge => todo ::= edge.to)
        }
      }
    }

    cfg.all.flatMap { block =>
      if (liveBlocks.contains(block.id))
        block.label +: liveBlocks(block.id)
      else Nil
    }
  }

  private def interpretLinktimeDefn(defn: nir.Defn.Define): nir.Val = {
    require(defn.attrs.isLinktimeResolved)
    defn.insts match {
      case Seq(_: nir.Inst.Label, nir.Inst.Ret(value))
          if !value.isInstanceOf[nir.Val.Local] =>
        value

      case _ =>
        val insts = defn.insts.toArray
        if (insts.isEmpty || !insts(0).isInstanceOf[nir.Inst.Label]) {
          scalanative.util.unsupported(
            "Linktime resolved method must start with a label"
          )
        }

        val labelIndex = nir.LocalMap.empty[Int]
        var idx = insts.length - 1
        while (idx >= 0) {
          insts(idx) match {
            case label: nir.Inst.Label =>
              if (!labelIndex.contains(label.id)) {
                labelIndex(label.id) = idx
              }
            case _ => ()
          }
          idx -= 1
        }

        val locals = nir.LocalMap.empty[nir.Val]

        def resolveVal(value: nir.Val): nir.Val = value match {
          case local: nir.Val.Local => locals(local.id)
          case other                => other
        }

        def bindJumpTarget(next: nir.Next): Int = next match {
          case nir.Next.Label(id, values) =>
            if (!labelIndex.contains(id)) {
              scalanative.util.unsupported(
                s"Missing target label ${id.show} in linktime resolved method"
              )
            }
            val nextIdx = labelIndex(id)
            val nextLabel = insts(nextIdx).asInstanceOf[nir.Inst.Label]
            nextLabel.params match {
              case Nil =>
                if (values.nonEmpty) {
                  scalanative.util.unsupported(
                    "Arity mismatch in linktime resolved jump"
                  )
                }
              case Seq(param) =>
                values match {
                  case Seq(value) =>
                    locals(param.id) = resolveVal(value)
                  case _ =>
                    scalanative.util.unsupported(
                      "Arity mismatch in linktime resolved jump"
                    )
                }
              case params =>
                if (params.size != values.size) {
                  scalanative.util.unsupported(
                    "Arity mismatch in linktime resolved jump"
                  )
                }
                val resolved = values.map(resolveVal)
                val pIt = params.iterator
                val vIt = resolved.iterator
                while (pIt.hasNext) {
                  locals(pIt.next().id) = vIt.next()
                }
            }
            nextIdx

          case _ =>
            scalanative.util.unsupported(
              "Only normal labels are expected in linktime resolved methods"
            )
        }

        @tailrec
        def interpretFrom(pc: Int, steps: Int): nir.Val = {
          if (steps > insts.length) {
            scalanative.util.unsupported(
              "Cycle detected in linktime resolved method"
            )
          }
          if (pc >= insts.length) {
            scalanative.util.unsupported(
              "Unexpected end of block in linktime resolved method"
            )
          }
          insts(pc) match {
            case inst @ nir.Inst.Let(
                  id,
                  ReferencedPropertyOp(propertyName, ty),
                  nir.Next.None
                ) =>
              locals(id) = resolveLinktimeProperty(propertyName, Some(ty))(
                inst.pos
              ).nirValue
              interpretFrom(pc + 1, steps + 1)
            case nir.Inst.Ret(value) =>
              resolveVal(value)
            case nir.Inst.Jump(next) =>
              interpretFrom(bindJumpTarget(next) + 1, steps + 1)
            case branch: nir.Inst.LinktimeIf =>
              val jump = resolveLinktimeIf(branch)(branch.pos)
              interpretFrom(bindJumpTarget(jump.next) + 1, steps + 1)
            case other =>
              scalanative.util.unsupported(
                "Unexpected instruction found in linktime resolved method: " + other
              )
          }
        }

        interpretFrom(1, 0)
    }
  }

}

private[linker] object LinktimeValueResolver {
  type LinktimeValue = ComparableVal[Any]

  private def isMangledMemberName(name: String): Boolean =
    name.length > 2 &&
      name.charAt(0) == 'M' &&
      name.charAt(1) >= '0' &&
      name.charAt(1) <= '9'

  private def isSupportedLinktimeType(ty: nir.Type): Boolean = ty match {
    case nir.Type.Bool | nir.Type.Byte | nir.Type.Char | nir.Type.Short |
        nir.Type.Int | nir.Type.Long | nir.Type.Float | nir.Type.Double |
        nir.Type.Null =>
      true
    case nir.Type.Ref(name, _, _) => name == nir.Rt.String.name
    case _                        => false
  }

  private def isSupportedLinktimeVal(v: nir.Val): Boolean = v match {
    case _: nir.Val.String | nir.Val.True | nir.Val.False | _: nir.Val.Byte |
        _: nir.Val.Char | _: nir.Val.Short | _: nir.Val.Int | _: nir.Val.Long |
        _: nir.Val.Float | _: nir.Val.Double | nir.Val.Null =>
      true
    case _ => false
  }

  private def isEvaluatableLinktimeArg(v: nir.Val): Boolean = v match {
    case _: nir.Val.Local => true
    case other            => isSupportedLinktimeVal(other)
  }

  private def isInterpretableLinktimeCfg(insts: Seq[nir.Inst]): Boolean = {
    val it = insts.iterator
    if (!it.hasNext) return false
    var inBlock = false
    while (it.hasNext) {
      val inst = it.next()
      if (!inBlock) {
        if (!inst.isInstanceOf[nir.Inst.Label]) return false
        inBlock = true
      } else {
        inst match {
          case nir.Inst.Let(
                _,
                ReferencedPropertyOp(_, ty),
                nir.Next.None
              ) =>
            if (!isSupportedLinktimeType(ty)) return false
          case nir.Inst.LinktimeIf(
                _,
                nir.Next.Label(_, thenVals),
                nir.Next.Label(_, elseVals)
              ) =>
            if (!thenVals.forall(isEvaluatableLinktimeArg) ||
                !elseVals.forall(isEvaluatableLinktimeArg)) return false
            inBlock = false
          case nir.Inst.Jump(nir.Next.Label(_, values)) =>
            if (!values.forall(isEvaluatableLinktimeArg)) return false
            inBlock = false
          case nir.Inst.Ret(value) =>
            if (!isEvaluatableLinktimeArg(value)) return false
            inBlock = false
          case _ =>
            return false
        }
      }
    }
    !inBlock
  }

  object ReferencedPropertyOp {
    def unapply(op: nir.Op): Option[(String, nir.Type)] = op match {
      case nir.Op.Call(
            nir.Type.Function(_, retty),
            nir.Val.Global(nir.Linktime.PropertyResolveFunctionName, _),
            Seq(nir.Val.String(propertyName))
          ) =>
        Some((propertyName, retty))
      case _ => None
    }
  }

  case class ComparableVal[T: Ordering](value: T, nirValue: nir.Val)(implicit
      val ordering: Ordering[T]
  ) {
    def asAny: ComparableVal[Any] = this.asInstanceOf[ComparableVal[Any]]
  }

  object ComparableVal {
    def fromAny(value: Any): ComparableVal[_] = {
      value match {
        case v: Boolean =>
          ComparableVal(v, if (v) nir.Val.True else nir.Val.False)
        case v: Byte   => ComparableVal(v, nir.Val.Byte(v))
        case v: Char   => ComparableVal(v, nir.Val.Char(v))
        case v: Short  => ComparableVal(v, nir.Val.Short(v))
        case v: Int    => ComparableVal(v, nir.Val.Int(v))
        case v: Long   => ComparableVal(v, nir.Val.Long(v))
        case v: Float  => ComparableVal(v, nir.Val.Float(v))
        case v: Double => ComparableVal(v, nir.Val.Double(v))
        case v: String => ComparableVal(v, nir.Val.String(v))
        case other     =>
          throw new LinkingException(
            s"Unsupported value for link-time resolving: $other"
          )
      }
    }

    def fromNir(v: nir.Val): LinktimeValue = {
      v match {
        case nir.Val.String(value) => ComparableVal(value, v)
        case nir.Val.True          => ComparableVal(true, v)
        case nir.Val.False         => ComparableVal(false, v)
        case nir.Val.Byte(value)   => ComparableVal(value, v)
        case nir.Val.Char(value)   => ComparableVal(value, v)
        case nir.Val.Short(value)  => ComparableVal(value, v)
        case nir.Val.Int(value)    => ComparableVal(value, v)
        case nir.Val.Long(value)   => ComparableVal(value, v)
        case nir.Val.Float(value)  => ComparableVal(value, v)
        case nir.Val.Double(value) => ComparableVal(value, v)
        case nir.Val.Null          => ComparableVal(null, v)
        case other                 =>
          throw new LinkingException(
            s"Unsupported NIR value for link-time resolving: $other"
          )
      }
    }.asAny
  }

  object ComparableTuple {
    type ComparableTupleType =
      (Ordering[Any], ComparableVal[Any], ComparableVal[Any])
    def unapply(vals: (ComparableVal[_], ComparableVal[_])) = {
      vals match {
        case (l: ComparableVal[_], r: ComparableVal[_])
            if l.ordering == r.ordering =>
          Some((l.ordering, l, r))

        case (
              ComparableVal(lValue: Number, lNir),
              ComparableVal(rValue: Number, rNir)
            ) =>
          Some {
            (
              implicitly[Ordering[Double]],
              ComparableVal(lValue.doubleValue(), lNir).asAny,
              ComparableVal(rValue.doubleValue(), rNir)
            )
          }

        case _ | null => None
      }
    }.map(_.asInstanceOf[ComparableTupleType])
  }

}
