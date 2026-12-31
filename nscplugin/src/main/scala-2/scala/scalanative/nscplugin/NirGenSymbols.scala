package scala.scalanative

object NirGenSymbols {

  val jlClass = nir.Global.Top("java.lang.Class")

  val jlClassRef = nir.Type.Ref(jlClass)

  val jlObject = nir.Global.Top("java.lang.Object")

  val jlObjectRef = nir.Type.Ref(jlObject)

  val tuple2 = nir.Global.Top("scala.Tuple2")

  val tuple2Ref = nir.Type.Ref(tuple2)

  // Functions registered in scala.scalanative.reflect.Reflect
  val moduleLoader = nir.LambdaDescriptor.function(arity = 0)
  val classInstantiator = nir.LambdaDescriptor.function(arity = 1)

}
