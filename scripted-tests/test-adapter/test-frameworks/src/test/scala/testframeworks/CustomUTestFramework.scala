package zcustom

// Used instead of utest.runner.Framework when running without sbt. Its name is
// after utest in the alphabetical order, so it is not selected by accident.
class CustomUTestFramework extends utest.runner.Framework {
  override def setup(): Unit = println("Custom utest setup")
}
