# Debugging with LLDB

A program built by Scala Native can be debugged with [LLDB](https://lldb.llvm.org),
from its console or from any editor that drives it. The script
[ScalaNativeLLDBFormatter.py](https://github.com/scala-native/scala-native/blob/main/ScalaNativeLLDBFormatter.py)
teaches LLDB about Scala: it shows objects by their runtime class, Scala names
instead of mangled symbols, Java threads and virtual threads, and adds a set of
commands under `sn`.

## Building for the debugger

Debug metadata is opt-in. Both the Scala Native optimizer and the LLVM ones
remove or merge the values a debugger shows, so switch them off as well:

```scala
import scala.scalanative.build._

nativeConfig ~= {
  _.withSourceLevelDebuggingConfig(_.enableAll) // debug metadata
    .withOptimize(false) // no Scala Native optimizer
    .withMode(Mode.debug) // no LLVM optimizations
}
```

With these settings every local variable, parameter and `val` bound to a
constant keeps its value for the whole function, any line can hold a
breakpoint, and stepping follows the source line by line. With the optimizer
enabled, which is the default of the debug mode, most of it still works, but
values that it folds or inlines are gone and unused fields are removed.

## Loading the script

From the LLDB console:

```text
(lldb) command script import /path/to/ScalaNativeLLDBFormatter.py
```

To load it in every session, add that line to `~/.lldbinit`. Use the script from
the Scala Native version that built the program: it reads the memory layout of
objects, which changes between versions.

On macOS the build copies the script into the debug symbols of the program,
`<program>.dSYM`, where LLDB looks for it. It loads scripts found there only
when allowed to, which this line in `~/.lldbinit` does:

```text
settings set target.load-script-from-symbol-file true
```

Editors take LLDB commands to run when a session starts:

- VS Code with CodeLLDB: add the import to `initCommands` of the launch
  configuration.
- IntelliJ IDEA and CLion read `~/.lldbinit`.

## Values

`frame variable`, and the variables view of an editor, show a Scala object as
what it is at runtime, whatever the type of the variable or field that refers
to it: a value typed `Any` or as a trait can be read and expanded.

```text
(lldb) frame variable
(Person *) person = 0x000000700001dba0 Person("Ada", 36, Some("ada"))
(java.lang.Object *) any = 0x000000700001dbd0 Dog(name = "Rex", legs = 4, breed = "collie")
(scala.collection.immutable.List *) list = 0x000000700001ef10 List(1, 2, 3)
(scala.collection.immutable.Map *) ages = 0x000000700001f400 Map("a" -> 1, "b" -> 2)
```

Strings, boxed primitives, options, tuples, case classes, arrays, ranges,
exceptions, and the common collections of Scala and Java have summaries of
their own and their elements as children; a map lists its values by key. Other
objects show their fields, inherited ones first. `frame variable -R` shows the
raw value.

A reference is a pointer to LLDB, so its own syntax needs `->` to follow one
and cannot index a collection. `sn print` follows a path as written in Scala:

```text
(lldb) sn print person.nick.value
(java.lang.Object *) person.nick.value = "ada"
(lldb) sn print ages("a")
(lldb) sn print list(1)
```

## Frames, breakpoints and stepping

Backtraces and the thread list show Scala names, with the arguments of each
frame:

```text
(lldb) bt
* thread #1, stop reason = breakpoint 1.1
  * frame #0: 0x00000001000e5ee0 app`Test$.inner(n=1, label="deep") at Test.scala:52:10
    frame #1: 0x00000001000e5e2c app`Test$.outer(n=0) at Test.scala:48:45
    frame #2: 0x00000001000e4f10 app`Test$.main(args=Array()) at Test.scala:40:10
```

A breakpoint can be set on a line as usual, or on a method by its name:

```text
(lldb) breakpoint set -n inner
(lldb) sn break Test.inner
```

The first stops in every method of that name, in whatever class: that is all
LLDB knows of a Scala name. The second takes `Class.method`, where the class
may be given without its package and an object without its `$`, lists the
overloads it found, and takes `<init>` for a constructor.

`step` does not enter the runtime: the code that boxes a value or loads an
object on the way to a call is stepped over. `sn step-avoid scala. java.` makes
it skip these packages as well.

## Commands

| Command | |
|---|---|
| `sn bt [-a] [-f] [<count>]` | Backtrace without the frames of the runtime; `-a` for all threads, `-f` for every frame |
| `sn break <Class.method>` | Breakpoint on a method by its source name |
| `sn catch [<Class>]` | Stop when an exception is thrown, optionally only instances of a class; the throwing frame is frame #1 |
| `sn print [-d <depth>] <path>` | A value reached through fields and elements: `a.b(2).c`, `map("key")` |
| `sn obj <address or path>` | Class and superclasses, size, monitor owner and fields of an object |
| `sn threads [-b] [-f]` | Java threads; `-b` with backtraces, as `jstack` prints them |
| `sn monitors` | Threads waiting for a monitor, and the thread holding it |
| `sn vthreads [on \| off]` | Virtual threads and other suspended continuations |
| `sn gc` | Heap and threads as the garbage collector sees them |
| `sn step-avoid [<prefix>...]` | Packages that `step` does not enter |
| `sn demangle <symbol>...` | The Scala name of a mangled symbol |
| `sn help [<command>]` | |

## Threads

LLDB lists the threads of the operating system. `sn threads` tells which Java
thread each of them is, its state, what it waits for and who holds that, and
reports deadlocks:

```text
(lldb) sn threads
"main" #0 RUNNABLE, thread #1
    at Test$.run(n=0) at Test.scala:63
"worker-1" #8 BLOCKED (on a monitor), thread #3
    - waiting to lock java.lang.Object@0x70000349c0, held by "main"
    at Test$.$anonfun$2(lock$1=Object) at Test.scala:54
"worker-2" #9 daemon WAITING (parked), thread #4
    - parking to wait for java.util.concurrent.CountDownLatch$Sync@0x70000349f0
```

These commands only read the memory of the program. They work on one that
hangs, attached to with `lldb -p <pid>`, and on a core file.

`sn gc` shows whether a collection is stopping the threads and which of them
have not reached a safepoint yet, which is where to look when a program hangs
in the garbage collector.

### Virtual threads

A virtual thread that is not mounted on a carrier has its frames on a stack
that no thread of the system runs. The script lists every such stack as a
thread of its own, named after the virtual thread, so `thread list`, `bt` and
`frame variable` work on it:

```text
(lldb) thread list
  thread #7: tid = 0x5ca1a00000040, app`java.lang.VirtualThread.park() at VirtualThread.scala:563, name = 'virtual "fetcher" #14 PARKED'
```

`sn vthreads` lists them together with the virtual threads that are mounted,
and `sn vthreads off` removes them from the thread list. The same goes for any
suspended one-shot continuation, whether a virtual thread runs on it or not.
Up to 256 of them become threads; `sn vthreads` lists more. Such a thread
keeps its identifier for as long as the continuation stays suspended.

They are shown through the operating system plug-in of LLDB
(`target.process.python-os-plugin-path`). When another plug-in is already
configured the script leaves it in place; `sn vthreads on` replaces it.

### Garbage collector safepoints

With trap-based yieldpoints, the default of the release modes, the garbage
collector stops the threads by making them fault on a memory page. A debugger
reports each of these faults as a crash. The script resumes the program when
it stopped for nothing else, so that these stops go unnoticed.

## Limitations

- LLDB evaluates expressions as C++. `expr` can read a variable, but cannot
  call a Scala method or name a Scala type; use `sn print` and `sn obj`.
- The summaries know the collections of Scala 2.13 and 3. Those of Scala 2.12,
  and classes without a summary of their own, are shown by their fields.
- Showing suspended continuations as threads is implemented for AArch64 and
  x86-64; elsewhere `sn vthreads` lists them without backtraces.
- The script is not tested on Windows.
