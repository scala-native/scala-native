package java.net

trait DatagramSocketImplFactory {
  def createDatagramSocketImpl(): DatagramSocketImpl
}
