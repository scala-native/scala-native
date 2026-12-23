package scala.scalanative.javalibintf.testkit

object System {

  def setEnv(name: java.lang.String, value: java.lang.String): Unit =
    java.lang.EnvVars.set(name, value)

  def unsetEnv(name: java.lang.String): Unit =
    java.lang.EnvVars.unset(name)

}
