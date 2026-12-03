import sbt.Def

// sbt 1 has no Def.uncached
object UncachedCompat {
  implicit class DefUncachedCompat(d: Def.type) {
    def uncached[A](a: A): A = a
  }
}
