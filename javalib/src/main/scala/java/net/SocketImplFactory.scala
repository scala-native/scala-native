package java.net

trait SocketImplFactory {
  def createSocketImpl(): SocketImpl
}
