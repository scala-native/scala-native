package java.security

// Written from the API documentation of Java SE

import java.util.concurrent.CopyOnWriteArrayList
import java.{util => ju}

final class Security private ()

/** The installed providers, in order of preference.
 *
 *  The algorithms built into Scala Native belong to no provider, see
 *  [[Digests]]. The providers are the ones found by
 *  `ServiceLoader.load(classOf[Provider])`, which on Scala Native have to be
 *  enabled in `NativeConfig.serviceProviders`, and those added with
 *  `addProvider` or `insertProviderAt`.
 */
object Security {

  // Services are loaded on the first use of providers, which built-in
  // algorithms do not need
  private object Installed {
    val providers = new CopyOnWriteArrayList[Provider]()

    // Skips providers which cannot be created
    private val loaded =
      ju.ServiceLoader.load(classOf[Provider]).stream().iterator()
    while (loaded.hasNext())
      try insert(providers, loaded.next().get(), 0)
      catch { case _: Exception | _: ju.ServiceConfigurationError => () }
  }

  private def insert(
      providers: ju.List[Provider],
      provider: Provider,
      position: Int
  ): Int = providers.synchronized {
    if (find(providers, provider.getName()) != null) -1
    else {
      val size = providers.size()
      val index = if (position < 1 || position > size) size else position - 1
      providers.add(index, provider)
      index + 1
    }
  }

  private def find(providers: ju.List[Provider], name: String): Provider = {
    val it = providers.iterator()
    while (it.hasNext()) {
      val provider = it.next()
      if (provider.getName() == name) return provider
    }
    null
  }

  /** Inserts `provider` at the position counted from 1, or at the end if the
   *  position is out of range. Returns the position, or -1 if a provider of the
   *  same name is installed.
   */
  def insertProviderAt(provider: Provider, position: Int): Int =
    insert(Installed.providers, provider, position)

  def addProvider(provider: Provider): Int = insertProviderAt(provider, 0)

  def removeProvider(name: String): Unit = {
    val providers = Installed.providers
    // The lock of insert, which relies on the size of the list
    providers.synchronized(providers.removeIf(_.getName() == name))
  }

  def getProviders(): Array[Provider] =
    Installed.providers.toArray(new Array[Provider](0))

  def getProvider(name: String): Provider = find(Installed.providers, name)

  /** The names, in upper case, of the algorithms (not the aliases) of the
   *  service type, in any case: the built-in ones and those of the providers.
   */
  def getAlgorithms(serviceName: String): ju.Set[String] = {
    val names = new ju.HashSet[String]()
    if ("MessageDigest".equalsIgnoreCase(serviceName))
      Digests.names.foreach(names.add(_))
    Installed.providers.forEach { provider =>
      provider.getServices().forEach { service =>
        if (service.getType().equalsIgnoreCase(serviceName))
          names.add(service.getAlgorithm().toUpperCase())
      }
    }
    ju.Collections.unmodifiableSet(names)
  }

  /** The result of `create` for the first installed provider which has the
   *  algorithm, and for which `create` does not throw
   *  `NoSuchAlgorithmException`.
   */
  @throws[NoSuchAlgorithmException]
  private[security] def fromProviders[T](tpe: String, algorithm: String)(
      create: Provider.Service => T
  ): T = {
    var failure: NoSuchAlgorithmException = null
    val it = Installed.providers.iterator()
    while (it.hasNext()) {
      val service = it.next().getService(tpe, algorithm)
      if (service != null)
        try return create(service)
        catch {
          case e: NoSuchAlgorithmException => if (failure == null) failure = e
        }
    }
    if (failure != null) throw failure
    throw new NoSuchAlgorithmException(
      algorithm + " " + tpe + " not available"
    )
  }
}
