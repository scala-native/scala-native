package java.lang.reflect

import scala.annotation.tailrec

import scalanative.runtime.{Array => NativeArray, _}

object Array {
  def newInstance(componentType: Class[_], length: Int): AnyRef = {
    val ty = componentType
    if (ty eq null) throw new NullPointerException()
    if (length < 0) throw new NegativeArraySizeException(length.toString)

    if (ty.isPrimitive()) {
      if (ty == classOf[scala.Boolean]) new scala.Array[scala.Boolean](length)
      else if (ty == classOf[scala.Char]) new scala.Array[scala.Char](length)
      else if (ty == classOf[scala.Byte]) new scala.Array[scala.Byte](length)
      else if (ty == classOf[scala.Short]) new scala.Array[scala.Short](length)
      else if (ty == classOf[scala.Int]) new scala.Array[scala.Int](length)
      else if (ty == classOf[scala.Long]) new scala.Array[scala.Long](length)
      else if (ty == classOf[scala.Float]) new scala.Array[scala.Float](length)
      else if (ty == classOf[scala.Double])
        new scala.Array[scala.Double](length)
      else
        throw new IllegalArgumentException(
          "Cannot create an array of " + ty.getName()
        )
    } else if (ty eq classOf[Object]) {
      new scala.Array[Object](length)
    } else {
      ObjectArray.alloc(length, ArrayClassCache.of(ty))
    }
  }

  // Of array types, as in the JVM
  private final val MaxDimensions = 255

  def newInstance(
      componentType: Class[_],
      dimensions: scala.Array[scala.Int]
  ): AnyRef = {
    if (componentType eq null)
      throw new NullPointerException()
    if (dimensions.length == 0)
      throw new IllegalArgumentException("Empty dimensions array")

    // Checked before creating any class, which stays in the runtime class pool
    var rank = dimensions.length
    var inner: Class[_] = componentType.getComponentType()
    while (inner != null) {
      rank += 1
      inner = inner.getComponentType()
    }
    if (rank > MaxDimensions)
      throw new IllegalArgumentException(
        "Cannot create an array type with more than " + MaxDimensions +
          " dimensions"
      )
    var idx = 0
    while (idx < dimensions.length) {
      if (dimensions(idx) < 0)
        throw new NegativeArraySizeException(dimensions(idx).toString)
      idx += 1
    }

    // Class of the outermost array
    var cls: Class[_] = componentType
    var level = 0
    while (level < dimensions.length) {
      cls = ArrayClasses.of(cls)
      level += 1
    }

    // The class of each nested array is the component of its parent's class
    def fill(idx: Int, arrayClass: Class[_]): AnyRef = {
      val length = dimensions(idx)
      if (length < 0) throw new NegativeArraySizeException(length.toString)

      if (idx == dimensions.length - 1 && componentType.isPrimitive()) {
        newInstance(componentType, length)
      } else {
        val arr = ObjectArray.alloc(
          length,
          Intrinsics.castObjectToRawPtr(arrayClass)
        )
        if (idx < dimensions.length - 1) {
          val component = arrayClass.getComponentType()
          var i = 0
          while (i < length) {
            arr.update(i, fill(idx + 1, component))
            i += 1
          }
        }
        arr
      }
    }

    fill(0, cls)
  }

  def getLength(array: AnyRef): Int = array match {
    // yes, this is kind of stupid, but that's how it is
    case array: Array[_] => array.asInstanceOf[NativeArray[_]].length
    case null            => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def get(array: AnyRef, index: Int): AnyRef = array match {
    case array: Array[Object]        => array(index)
    case array: Array[scala.Boolean] => java.lang.Boolean.valueOf(array(index))
    case array: Array[scala.Char]   => java.lang.Character.valueOf(array(index))
    case array: Array[scala.Byte]   => java.lang.Byte.valueOf(array(index))
    case array: Array[scala.Short]  => java.lang.Short.valueOf(array(index))
    case array: Array[scala.Int]    => java.lang.Integer.valueOf(array(index))
    case array: Array[scala.Long]   => java.lang.Long.valueOf(array(index))
    case array: Array[scala.Float]  => java.lang.Float.valueOf(array(index))
    case array: Array[scala.Double] => java.lang.Double.valueOf(array(index))
    case null                       => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def getBoolean(array: AnyRef, index: Int): Boolean = array match {
    case array: Array[scala.Boolean] => array(index)
    case null                        => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def getChar(array: AnyRef, index: Int): Char = array match {
    case array: Array[scala.Char] => array(index)
    case null                     => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def getByte(array: AnyRef, index: Int): Byte = array match {
    case array: Array[scala.Byte] => array(index)
    case null                     => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def getShort(array: AnyRef, index: Int): Short = array match {
    case array: Array[scala.Short] => array(index)
    case array: Array[scala.Byte]  => array(index)
    case null                      => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def getInt(array: AnyRef, index: Int): Int = array match {
    case array: Array[scala.Int]   => array(index)
    case array: Array[scala.Char]  => array(index)
    case array: Array[scala.Byte]  => array(index)
    case array: Array[scala.Short] => array(index)
    case null                      => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def getLong(array: AnyRef, index: Int): Long = array match {
    case array: Array[scala.Long]  => array(index)
    case array: Array[scala.Char]  => array(index)
    case array: Array[scala.Byte]  => array(index)
    case array: Array[scala.Short] => array(index)
    case array: Array[scala.Int]   => array(index)
    case null                      => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def getFloat(array: AnyRef, index: Int): Float = array match {
    case array: Array[scala.Float] => array(index)
    case array: Array[scala.Char]  => array(index)
    case array: Array[scala.Byte]  => array(index)
    case array: Array[scala.Short] => array(index)
    case array: Array[scala.Int]   => array(index).toFloat
    case array: Array[scala.Long]  => array(index).toFloat
    case null                      => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def getDouble(array: AnyRef, index: Int): Double = array match {
    case array: Array[scala.Double] => array(index)
    case array: Array[scala.Char]   => array(index)
    case array: Array[scala.Byte]   => array(index)
    case array: Array[scala.Short]  => array(index)
    case array: Array[scala.Int]    => array(index)
    case array: Array[scala.Long]   => array(index).toDouble
    case array: Array[scala.Float]  => array(index)
    case null                       => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def set(array: AnyRef, index: Int, value: AnyRef): Unit = array match {
    case array: Array[Object] =>
      if (index < 0 || index >= array.length)
        throw new ArrayIndexOutOfBoundsException(
          "Index " + index + " out of bounds for length " + array.length
        )
      val component = array.getClass.getComponentType
      if (value != null && !component.isInstance(value))
        throw new IllegalArgumentException(
          "Cannot store an instance of " + value.getClass.getName +
            " in an array of class " + array.getClass.getName
        )
      array(index) = value
    case null => throw new NullPointerException()
    case _    =>
      (value: Any) match {
        case value: scala.Boolean => setBoolean(array, index, value)
        case value: scala.Char    => setChar(array, index, value)
        case value: scala.Byte    => setByte(array, index, value)
        case value: scala.Short   => setShort(array, index, value)
        case value: scala.Int     => setInt(array, index, value)
        case value: scala.Long    => setLong(array, index, value)
        case value: scala.Float   => setFloat(array, index, value)
        case value: scala.Double  => setDouble(array, index, value)
        case _                    =>
          throw new IllegalArgumentException("argument type mismatch")
      }
  }

  def setBoolean(array: AnyRef, index: Int, value: Boolean): Unit =
    array match {
      case array: Array[scala.Boolean] => array(index) = value
      case null                        => throw new NullPointerException()
      case _                           =>
        throw new IllegalArgumentException("argument type mismatch")
        throw new IllegalArgumentException("argument type mismatch")
    }

  def setChar(array: AnyRef, index: Int, value: Char): Unit = array match {
    case array: Array[scala.Char]   => array(index) = value
    case array: Array[scala.Int]    => array(index) = value
    case array: Array[scala.Long]   => array(index) = value
    case array: Array[scala.Float]  => array(index) = value
    case array: Array[scala.Double] => array(index) = value
    case null                       => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def setByte(array: AnyRef, index: Int, value: Byte): Unit = array match {
    case array: Array[scala.Byte]   => array(index) = value
    case array: Array[scala.Short]  => array(index) = value
    case array: Array[scala.Int]    => array(index) = value
    case array: Array[scala.Long]   => array(index) = value
    case array: Array[scala.Float]  => array(index) = value
    case array: Array[scala.Double] => array(index) = value
    case null                       => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def setShort(array: AnyRef, index: Int, value: Short): Unit = array match {
    case array: Array[scala.Short]  => array(index) = value
    case array: Array[scala.Int]    => array(index) = value
    case array: Array[scala.Long]   => array(index) = value
    case array: Array[scala.Float]  => array(index) = value
    case array: Array[scala.Double] => array(index) = value
    case null                       => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def setInt(array: AnyRef, index: Int, value: Int): Unit = array match {
    case array: Array[scala.Int]    => array(index) = value
    case array: Array[scala.Long]   => array(index) = value
    case array: Array[scala.Float]  => array(index) = value.toFloat
    case array: Array[scala.Double] => array(index) = value
    case null                       => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def setLong(array: AnyRef, index: Int, value: Long): Unit = array match {
    case array: Array[scala.Long]   => array(index) = value
    case array: Array[scala.Float]  => array(index) = value.toFloat
    case array: Array[scala.Double] => array(index) = value.toDouble
    case _                          =>
      throw new IllegalArgumentException("argument type mismatch")
  }

  def setFloat(array: AnyRef, index: Int, value: Float): Unit = array match {
    case array: Array[scala.Float]  => array(index) = value
    case array: Array[scala.Double] => array(index) = value
    case null                       => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }

  def setDouble(array: AnyRef, index: Int, value: Double): Unit = array match {
    case array: Array[scala.Double] => array(index) = value
    case null                       => throw new NullPointerException()
    case _ => throw new IllegalArgumentException("argument type mismatch")
  }
}
