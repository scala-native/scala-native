package java.security

@FunctionalInterface
trait PrivilegedAction[T] {
  def run(): T
}
