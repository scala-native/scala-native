package java.security

// Written from the API documentation of Java SE

import java.{util => ju}

import scala.scalanative.reflect.Reflect

/** A named set of algorithm implementations, which it adds with `putService`.
 *
 *  Entries of the `Properties` do not define services, unlike in the JDK, where
 *  `put("MessageDigest.X", className)` is an older way to add one.
 */
abstract class Provider private (
    name: String,
    versionStr: String,
    version: Double,
    info: String
) extends ju.Properties {
  import Provider._

  // By their type and algorithm, and by their type and aliases
  private val services = new ju.LinkedHashMap[String, Service]()
  private val aliased = new ju.HashMap[String, Service]()

  putIdentity()

  // These also make providers differ in equals, which compares the entries
  private def putIdentity(): Unit = {
    put("Provider.id name", String.valueOf(name))
    put("Provider.id version", String.valueOf(versionStr))
    put("Provider.id info", String.valueOf(info))
    put("Provider.id className", getClass().getName())
  }

  @deprecated("Use Provider(String, String, String)", "9")
  protected def this(name: String, version: Double, info: String) =
    this(name, String.valueOf(version), version, info)

  protected def this(name: String, versionStr: String, info: String) =
    this(name, versionStr, Provider.parseVersion(versionStr), info)

  def getName(): String = name

  @deprecated("Use getVersionStr()", "9")
  def getVersion(): Double = version

  def getVersionStr(): String = versionStr

  def getInfo(): String = info

  /** Applies a configuration, which this provider does not take. */
  def configure(configArg: String): Provider =
    throw new UnsupportedOperationException("configure is not supported")

  def isConfigured(): Boolean = true

  override def toString(): String = name + " version " + versionStr

  /** Removes all services and entries, except those which identify it. */
  override def clear(): Unit = {
    services.synchronized {
      services.clear()
      aliased.clear()
    }
    super.clear()
    putIdentity()
  }

  /** The service of `type` and `algorithm`, or one of its aliases, in any case,
   *  or null.
   */
  def getService(`type`: String, algorithm: String): Service = {
    val k = key(
      ju.Objects.requireNonNull(`type`),
      ju.Objects.requireNonNull(algorithm)
    )
    services.synchronized {
      val service = services.get(k)
      if (service != null) service else aliased.get(k)
    }
  }

  /** An unmodifiable set of all services. */
  def getServices(): ju.Set[Service] = services.synchronized {
    ju.Collections.unmodifiableSet(
      new ju.LinkedHashSet[Service](services.values())
    )
  }

  /** Adds `s`, in place of any service of the same type and algorithm. */
  protected def putService(s: Service): Unit = {
    if (s.getProvider() ne this)
      throw new IllegalArgumentException("service of another provider")
    val k = key(s.getType(), s.getAlgorithm())
    services.synchronized {
      val replaced = services.get(k)
      if (replaced != null) removeService(replaced)
      services.put(k, s)
      s.aliases.forEach(alias => aliased.put(key(s.getType(), alias), s))
    }
  }

  /** Removes `s`, if it is a service of this provider. */
  protected def removeService(s: Service): Unit =
    services.synchronized {
      if (services.values().remove(s)) aliased.values().removeIf(_ eq s)
    }
}

object Provider {

  private def key(tpe: String, algorithm: String): String =
    (tpe + "." + algorithm).toUpperCase()

  /** The major and minor version, like 1.2 of "1.2.3" or "1.2-RC1", or 0. */
  private def parseVersion(version: String): Double =
    if (version == null) 0.0
    else {
      var dots = 0
      var end = 0
      while (end < version.length() && {
            val c = version.charAt(end)
            if (c == '.') dots += 1
            // The first character may be a sign
            dots < 2 && (end == 0 || (c != '-' && c != '+'))
          }) end += 1
      try java.lang.Double.parseDouble(version.substring(0, end))
      catch { case _: NumberFormatException => 0.0 }
    }

  /** An algorithm of a provider. Override `newInstance` to create its
   *  implementation. The default one instantiates the class `className`, which
   *  on Scala Native has to be annotated with `@EnableReflectiveInstantiation`.
   */
  class Service(
      provider: Provider,
      `type`: String,
      algorithm: String,
      className: String,
      aliasList: ju.List[String],
      attributes: ju.Map[String, String]
  ) {
    ju.Objects.requireNonNull(provider)
    ju.Objects.requireNonNull(`type`)
    ju.Objects.requireNonNull(algorithm)
    ju.Objects.requireNonNull(className)

    private[security] val aliases: ju.List[String] =
      if (aliasList == null) ju.Collections.emptyList()
      else new ju.ArrayList[String](aliasList)

    private val attributeMap =
      new ju.TreeMap[String, String](String.CASE_INSENSITIVE_ORDER)
    if (attributes != null) attributeMap.putAll(attributes)

    final def getType(): String = `type`

    final def getAlgorithm(): String = algorithm

    final def getProvider(): Provider = provider

    final def getClassName(): String = className

    final def getAttribute(name: String): String =
      attributeMap.get(ju.Objects.requireNonNull(name))

    @throws[NoSuchAlgorithmException]
    def newInstance(constructorParameter: Object): Object =
      try {
        if (constructorParameter != null)
          throw new InvalidParameterException(
            `type` + " takes no constructor parameter"
          )
        Reflect
          .lookupInstantiatableClass(className)
          .getOrElse(throw new ClassNotFoundException(className))
          .newInstance()
          .asInstanceOf[Object]
      } catch {
        case e: Exception =>
          throw new NoSuchAlgorithmException(
            "Cannot create " + className + " for " + toString(),
            e
          )
      }

    override def toString(): String =
      provider.getName() + ": " + `type` + "." + algorithm + " -> " + className
  }
}
