package java.security

@FunctionalInterface
trait PrivilegedExceptionAction[T] {
  @throws[Exception]
  def run(): T
}
