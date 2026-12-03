package runtime

import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

import scala.compiletime.uninitialized

import microbench.*

@State(Scope.Thread)
@BenchmarkMode(Array(Mode.AverageTime))
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(1)
class Utf8Inputs:
  @Param(Array("latin", "cjk", "emoji", "mixed"))
  var input: String = uninitialized
  private var bytes: Array[Byte] = uninitialized

  @Setup(Level.Trial) def prepare(): Unit =
    val fragment = input match
      case "latin" => "żółćęśąź"
      case "cjk"   => "基准测试混合文字"
      case "emoji" => "😀🚀🦊🌍"
      case "mixed" => "id:42 状态=正常; café 😀; "
    bytes =
      (fragment * (1024 / fragment.length)).getBytes(StandardCharsets.UTF_8)

  @Benchmark def decode(): String =
    new String(bytes, StandardCharsets.UTF_8)
