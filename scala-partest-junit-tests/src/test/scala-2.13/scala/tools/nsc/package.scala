package scala.tools

/** Interpolator of the compiler used by `ArrayDequeTest` */
package object nsc {
  implicit class `strip margin`(sc: StringContext) {
    def sm(args: Any*): String = sc.s(args: _*).stripMargin
  }
}
