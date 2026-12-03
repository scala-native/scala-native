package runtime

import java.util.concurrent.TimeUnit

import microbench.*

/** Creating exceptions, which captures a stack trace, on the benchmark thread
 *  and on a virtual thread (#5474). Each operation creates
 *  `ThreadExceptions.Batch` of them, so starting and joining the virtual thread
 *  hardly counts; divide by it for the cost of one.
 */
@State(Scope.Thread)
@BenchmarkMode(Array(Mode.AverageTime))
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(1)
class ThreadExceptions:
  @Param(Array("platform", "virtual")) var thread: String = ""
  @Param(Array("0", "32")) var depth: Int = 0
  @volatile private var created = 0

  // The store after the call keeps LLVM from turning the recursion into a loop
  @noinline private def createAt(d: Int): Int =
    if d <= 0 then
      var i = 0
      while i < ThreadExceptions.Batch do
        if new InterruptedException() ne null then created += 1
        i += 1
      created
    else
      val result = createAt(d - 1)
      created = result
      result

  @Benchmark def create(): Int =
    if thread == "virtual" then
      var result = 0
      Thread.ofVirtual().start(() => result = createAt(depth)).join()
      result
    else createAt(depth)

object ThreadExceptions:
  final val Batch = 256
