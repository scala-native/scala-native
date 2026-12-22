package java.lang

import java.lang.constant.Constable

final class Boolean(val _value: scala.Boolean)
    extends Comparable[Boolean]
    with Constable
    with java.io.Serializable {
  def booleanValue(): scala.Boolean =
    _value

  @inline def this(s: String) =
    this(Boolean.parseBoolean(s))

  @inline override def equals(that: Any): scala.Boolean =
    (this eq that.asInstanceOf[AnyRef]) || (that match {
      case other: Boolean =>
        _value == other._value
      case _ =>
        false
    })

  @inline override def hashCode(): Int =
    Boolean.hashCode(_value)

  @inline override def compareTo(that: Boolean): Int =
    Boolean.compare(_value, that._value)

  @inline override def toString(): String =
    Boolean.toString(_value)

  /*
   * Ported from ScalaJS
   *
   * Methods on scala.Boolean
   * The following methods are only here to properly support reflective calls
   * on boxed primitive values. YOU WILL NOT BE ABLE TO USE THESE METHODS, since
   * we use the true javalib to lookup symbols, this file contains only
   * implementations.
   */

  protected def unary_! : scala.Boolean = !_value
  protected def ||(x: scala.Boolean): scala.Boolean = _value || x
  protected def &&(x: scala.Boolean): scala.Boolean = _value && x
  protected def |(x: scala.Boolean): scala.Boolean = _value | x
  protected def &(x: scala.Boolean): scala.Boolean = _value & x
  protected def ^(x: scala.Boolean): scala.Boolean = _value ^ x
}

object Boolean {
  final val TYPE =
    scala.Predef.classOf[scala.scalanative.runtime.PrimitiveBoolean]
  @inline final def TRUE: Boolean = valueOf(true)
  @inline final def FALSE: Boolean = valueOf(false)

  @inline def compare(x: scala.Boolean, y: scala.Boolean): scala.Int =
    if (x == y) 0 else if (x) 1 else -1

  @inline def getBoolean(name: String): scala.Boolean =
    parseBoolean(System.getProperty(name))

  @inline def hashCode(b: scala.Boolean): scala.Int =
    if (b) 1231 else 1237

  @inline def logicalAnd(a: scala.Boolean, b: scala.Boolean): scala.Boolean =
    a && b

  @inline def logicalOr(a: scala.Boolean, b: scala.Boolean): scala.Boolean =
    a || b

  @inline def logicalXor(a: scala.Boolean, b: scala.Boolean): scala.Boolean =
    a ^ b

  @inline def parseBoolean(s: String): scala.Boolean =
    (s != null) && s.equalsIgnoreCase("true")

  @inline def toString(b: scala.Boolean): String =
    if (b) "true" else "false"

  // A box conversion: the boxes of cached values are allocated statically, see Lower.BoxCaches
  @inline def valueOf(booleanValue: scala.Boolean): Boolean =
    scala.Boolean.box(booleanValue)

  @inline def valueOf(s: String): Boolean =
    valueOf(parseBoolean(s))
}
