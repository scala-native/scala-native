package runtime

import java.util.concurrent.TimeUnit

import microbench.*

/** Creating exceptions on the benchmark thread and on a virtual thread
 *  (#5474). Each operation creates 256 of them, so starting the virtual thread
 *  hardly counts.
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
  private var created = 0

  // The store after the call keeps LLVM from turning the recursion into a loop
  @noinline private def createAt(d: Int): Unit =
    if d > 0 then createAt(d - 1)
    else
      var i = 0
      while i < 256 do
        if new InterruptedException() ne null then i += 1
    created += 1

  @Benchmark def create(): Int =
    if thread == "virtual" then
      Thread.ofVirtual().start(() => createAt(depth)).join()
    else createAt(depth)
    created
