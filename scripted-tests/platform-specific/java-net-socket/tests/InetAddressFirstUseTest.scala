import java.net.InetAddress

// Issue #2808: name resolution must work before any socket was created.
// Each run performs a single lookup so it is the first use in its process.
object InetAddressFirstUseTest {
  def main(args: Array[String]): Unit = args.headOption match {
    case Some("getAllByName") =>
      val all = InetAddress.getAllByName("localhost")
      assert(all != null && all.nonEmpty, "getAllByName(localhost)")
      assert(all.forall(_.isLoopbackAddress()), all.mkString(", "))
    case Some("getByName") =>
      assert(InetAddress.getByName("localhost").isLoopbackAddress())
    case Some("getLocalHost") =>
      assert(InetAddress.getLocalHost() != null)
    case other =>
      throw new IllegalArgumentException(s"unknown lookup: $other")
  }
}
