import java.net.InetAddress

// Issue #2808: name resolution must work before any socket was created.
object InetAddressFirstUseTest {
  def main(args: Array[String]): Unit = {
    val all = InetAddress.getAllByName("localhost")
    assert(all != null && all.nonEmpty, "getAllByName(localhost)")
    assert(all.forall(_.isLoopbackAddress()), all.mkString(", "))
    assert(InetAddress.getByName("localhost").isLoopbackAddress())
    assert(InetAddress.getLocalHost() != null)
  }
}
