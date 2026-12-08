package scala.scalanative
package codegen

private[scalanative] object DebugVariables {

  /** Names of the `var`s of a function, before or after they are lowered to
   *  stack slots. The constant a `var` is initialized with is named after it as
   *  well, see `NirGenExpr.genValDef`, but is not a variable of its own: the
   *  variable is its slot.
   */
  def mutableVariableNames(
      insts: Iterable[nir.Inst],
      localNames: nir.LocalNames
  ): Set[nir.LocalName] =
    if (localNames.isEmpty) Set.empty
    else
      insts.iterator.collect {
        case nir.Inst.Let(id, _: nir.Op.Var | _: nir.Op.Stackalloc, _)
            if localNames.contains(id) =>
          localNames(id)
      }.toSet
}
