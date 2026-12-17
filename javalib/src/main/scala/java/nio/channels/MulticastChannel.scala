package java.nio.channels

import java.net.{InetAddress, NetworkInterface}

/** @since JDK 1.7 */
trait MulticastChannel extends NetworkChannel {
  def join(group: InetAddress, interf: NetworkInterface): MembershipKey

  def join(
      group: InetAddress,
      interf: NetworkInterface,
      source: InetAddress
  ): MembershipKey

  def close(): Unit
}
