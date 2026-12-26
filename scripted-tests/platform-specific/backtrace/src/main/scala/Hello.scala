object Hello {
  @noinline def main(args: Array[String]): Unit = f()

  @noinline def f() = g()

  @noinline def g() = error()

  @noinline def error() = {
    val stacktrace = new Error("test").getStackTrace().toList

    val actual = stacktrace.map(_.toString).filter { elem =>
      elem.startsWith("Hello")
    }
    val expectedHello = List(
      "Hello$.error(Hello.scala:9)",
      "Hello$.g(Hello.scala:6)",
      "Hello$.f(Hello.scala:4)",
      "Hello$.main(Hello.scala:2)",
      "Hello.main(Hello.scala:2)"
    )
    assert(actual == expectedHello, s"actual:\n${actual.mkString("\n")}")
  }
}
