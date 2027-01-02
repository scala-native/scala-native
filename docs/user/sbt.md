# Building projects with sbt

If you have reached this section you probably have a system that is now
able to compile and run Scala Native programs.

## Minimal sbt project

The easiest way to make a fresh project is to use our official gitter8
template. In an empty working directory, execute:

    sbt new scala-native/scala-native.g8

*Note:*
On Windows, new project should not be created in `mounted`
directories, like external storage devices.
In the case of WSL2 (Windows Subsystem Linux), Windows file system
drives like `C` or `D` are perceived as
`mounted`. So creating new projects in these locations will
not work.
In the WSL2 environment, it is recommended to create projects in the
user files path, e.g `/home/<USER>/sn-projects`.


This will:
-   start sbt.
-   prompt for a project name
-   use the [.g8 template](https://github.com/scala-native/scala-native.g8/tree/main/src/main/g8) to generate a basic project with that name.
-   create a project sub-directory with the project name.
-   copy the contents at these template links to the corresponding location in this new project sub-directory.
    -   [project/plugins.sbt](https://github.com/scala-native/scala-native.g8/blob/main/src/main/g8/project/plugins.sbt) adds the Scala Native plugin dependency and its version.
    -   [project/build.properties](https://github.com/scala-native/scala-native.g8/blob/main/src/main/g8/project/build.properties) specifies the sbt version.
    -   [build.sbt](https://github.com/scala-native/scala-native.g8/blob/main/src/main/g8/build.sbt) enables the plugin and specifies the Scala version.
    -   [src/main/scala/Main.scala](https://github.com/scala-native/scala-native.g8/blob/main/src/main/g8/src/main/scala/Main.scala) is a minimal application.
        ```scala
            object Main {
              def main(args: Array[String]): Unit =
                println("Hello, world!")
            }
        ```

To use the new project:

-   Change the current working directory to the new project directory.
    > -   For example, on linux with a project named
    >     AnswerToProjectNamePrompt, type
    >     `cd AnswerToProjectNamePrompt`.
-   Type `sbt run`.

This will get everything compiled and should have the expected output!

Please refer to the [faq](../faq.md) if you encounter
any problems.

The generated project is a starting point. After the first run, you
should review the software versions in the generated files and,
possibly, update or customize them.
[Scaladex](https://index.scala-lang.org/) is a useful resource for
software versions.


## Sbt settings and tasks

Use `nativeConfig` in `sbt` to provide settings. This is
often done in a project's `build.sbt`.

**Warning**: If you change settings you should clean your project to
remove generated code to be safe.

Scala Native starts execution with a `NativeConfig` value produced by
the `nativeConfig` task, with defaults at `Global` scope (discovered
compiler, LTO, GC, and so on). `ThisBuild / nativeConfig` is defined to
delegate to that global default.

Each `withX()` method creates a new `NativeConfig` with the indicated `X`
value set. All other fields are copied from the object being transformed.

To inspect the effective config at a scope:

    show ThisBuild / nativeConfig
    show Compile / nativeConfig

### Scoped `nativeConfig`

`nativeConfig` is an sbt **task** (`TaskKey[NativeConfig]`). When a link
task runs (`nativeLink`, `nativeLinkReleaseFast`, or
`nativeLinkReleaseFull`), it resolves `nativeConfig` using sbt’s scope
delegation, from more specific to more general, for example:

`Compile / nativeLinkReleaseFull / nativeConfig` → `Compile / nativeConfig`
→ `nativeConfig` (project) → `ThisBuild / nativeConfig` → `Global / nativeConfig`

So you can set defaults for the whole build, override per project, per
configuration (`Compile` / `Test`), or per link task, for example:

```scala
Compile / nativeConfig ~= { _.withLTO(LTO.none) }

Compile / nativeLinkReleaseFast / nativeConfig ~= { _.withLTO(LTO.thin) }
```

The plugin pre-defines task defaults that apply the appropriate
optimization mode to `nativeLinkReleaseFast / nativeConfig`
(`Mode.releaseFast`) and `nativeLinkReleaseFull / nativeConfig`
(`Mode.releaseFull`). Prefer `~=` when overriding these task-scoped
configs so the mode default is preserved; using `:=` replaces the
default and you must opt back into the desired mode yourself.

Use `inspect tree Compile / nativeLinkReleaseFast` to see how scopes
resolve in your build.

On sbt 2.x, task results are cached using `sjsonnew.JsonFormat`. The Scala
Native plugin exports a `given JsonFormat[NativeConfig]` from
`ScalaNativePlugin.autoImport`, so `nativeConfig` assignments participate
in caching like other tasks. The codec serializes `NativeConfig` as JSON
objects and arrays (not a single opaque string). Link-time map entries must
use the primitive and string types allowed by `nativeConfig`; values of type
`nir.Val` are not supported in `linktimeProperties` for this serialization.

To show `nativeConfig` in the enclosing scope (for example `Compile` when
you are in a `compile` session):

    show nativeConfig

To set a new value and replace any previous setting:

``` scala
import scala.scalanative.build._

nativeConfig ~= {
  _.withLTO(LTO.thin)
    .withMode(Mode.releaseFast)
    .withGC(GC.commix)
}
```

To append a value to the right of any previous setting:

``` scala
import scala.scalanative.build._

// Enable verbose reporting during compilation
nativeConfig ~= { c =>
  c.withCompileOptions(_ :+ "-v")
}

// Use an alternate linker
nativeConfig ~= { c =>
  c.withLinkingOptions(c.linkingOptions ++ Seq("-fuse-ld=mold"))
}

/* The keen observer will note that "-fuse-ld=mold" could also have been
 *  set using "withCompileOptions".
 */
```

Certain settings such as standard settings and exception settings only apply to
C files and C++ files respectively. Refer to the
[Clang Command Guide](https://clang.llvm.org/docs/CommandGuide/clang.html).

Set C and C++ only options using the folowing in `sbt`:

```scala
// Example setting standard flags
// Other C or C++ flags can be added to the `Seq`
// To enable C++ exceptions, add `"-fcxx-exceptions"` to `cppOptions`
// It also makes Scala code use C++ exceptions, which links the C++ runtime
nativeConfig ~= {
  _.withCOptions(Seq("-std=c17"))
  .withCppOptions(Seq("-std=c++17"))
}
```
Note: These apply to all library units where the library has not specified
settings. See [Native Code in your Application or Library](native.md)

| Since  | Name                    | Type            | Description                                                                   |
|--------|-------------------------|-----------------|-------------------------------------------------------------------------------|
| 0.1    | `compile`               | `Analysis`      | Compile Scala code to NIR                                                     |
| 0.1    | `run`                   | `Unit`          | Compile, link and run the generated binary                                    |
| 0.1    | `package`               | `File`          | Similar to standard package with addition of NIR                              |
| 0.1    | `publish`               | `Unit`          | Similar to standard publish with addition of NIR (1)                          |
| 0.1    | `nativeLink`            | `File`          | Link NIR and generate native binary                                           |
| 0.4.0  | `nativeConfig`          | `Task[NativeConfig]` | Toolchain configuration (see scoped `nativeConfig` above)                |
| 0.5.0  | `nativeLinkReleaseFast` | `File`          | Alias for `nativeLink` using fast release build mode (2)                      |
| 0.5.0  | `nativeLinkReleaseFull` | `File`          | Alias for `nativeLink` using full release build mode (2)                      |

For the details of available `NativeConfig` options see [API](https://javadoc.io/doc/org.scala-native/tools_3/latest/scala/scalanative/build/NativeConfig.html)

1.  See [](sbt_publishing) and [](sbt_cross_compilation) for details.
2.  See [](sbt_compilation_modes) for details.

(sbt_compilation_modes)=
## Compilation modes

Scala Native supports three distinct linking modes:

1.  **debug.** (default)

    Default mode. Optimized for shortest compilation time. Runs fewer
    optimizations and is much more suited for iterative development
    workflow. Similar to clang's `-O0`.

2.  **release.** (deprecated since 0.4.0)

    Aliases to **release-full**.

3.  **release-fast.** (introduced in 0.4.0)

    Optimize for runtime performance while still trying to keep quick
    compilation time and small emitted code size. Similar to clang's
    `-O2` with addition of link-time optimization over the whole
    application code.

4.  **release-size.** (introduced in 0.5.0)

    Optimize for reduced output size while still trying to keep quick
    compilation time and relatively fast runtime performance. Similar to
    clang's `-Oz` with addition of link-time optimization over the
    whole application code.

    Stack traces name methods from a table emitted by the compiler,
    except on Apple platforms. This mode leaves the table empty, so
    without debug info, frames are named `<file>+0x<offset>`; use
    `addr2line` or a debugger with an unstripped build to resolve them.
    The offset is relative to the start of the file's image: for a
    non-PIE executable, add its load address (e.g. `0x400000`).

5.  **release-full.** (introduced in 0.4.0)

    Optimized for best runtime performance, even if hurts compilation
    time and code size. This mode includes a number of more aggressive
    optimizations such type-driven method duplication and more aggressive
    inliner. Similar to clang's `-O3` with addition of link-time
    optimization over the whole application code.

## Faster Builds During Development

Most of the time of an incremental build in the `debug` mode is spent on
analysing and optimizing the whole program, not in LLVM. For the shortest
time between an edit and a running program, skip the Scala Native optimizer:

```scala
nativeConfig ~= { _.withOptimize(false) }
```

The resulting program is larger and can be several times slower. Keep the
optimizer enabled when measuring performance and for released programs.

On Linux, linking with [LLD](https://lld.llvm.org), which has to be installed,
can also save time:

```scala
nativeConfig ~= { c => c.withLinkingOptions(c.linkingOptions :+ "-fuse-ld=lld") }
```

Windows builds already use LLD, and the toolchain of Apple does not include it.

Keep sbt running between builds. The first builds in a new sbt session take
several times longer than the later ones.

Between builds, sbt keeps in memory what was read from the jars of the
libraries. This can take several hundred megabytes, depending on the size of the
program. The JVM frees this memory when it runs short of it. To free it at the
next garbage collection that processes soft references instead, at the cost of
slower builds, add this line to the `.jvmopts` file of the project and restart
sbt. It applies to all soft references in the JVM of sbt:

```
-XX:SoftRefLRUPolicyMSPerMB=0
```

## Garbage collectors

1.  **immix.** (default since 0.3.8, introduced in 0.3)

    Immix is a mostly-precise mark-region tracing garbage collector.
    More information about the collector is available as part of the
    original [0.3.0
    announcement](https://github.com/scala-native/scala-native/releases/tag/v0.3.0).

2.  **commix.** (introduced in 0.4)

    Commix is parallel mark and concurrent sweep garbage collector based
    on Immix

3.  **boehm.** (default through 0.3.7)

    Conservative generational garbage collector. More information is
    available at the [GitHub project "ivmai/bdgc" page](https://github.com/ivmai/bdwgc).

4.  **none.** (experimental, introduced in 0.2)

    Garbage collector that allocates things without ever freeing them.
    Useful for short-running command-line applications or applications
    where garbage collections pauses are not acceptable.

The selected garbage collector is tuned with
`nativeConfig.withGarbageCollectorConfig`, which sets heap sizes, the
number of GC threads, logging and more, and fails the build on settings
the collector does not support:

``` scala
nativeConfig ~= {
  _.withGC(GC.commix)
    .withGarbageCollectorConfig(_.withMaxHeapSize(2.gb).withThreads(4))
}
```

All the settings, their defaults and environment variables are listed in
[runtime settings](./runtime.md).

## Link-Time Optimization (LTO)

Scala Native relies on link-time optimization to maximize runtime
performance of release builds. There are three possible modes that are
currently supported:

1.  **none.** (default)

    Does not inline across Scala/C boundary. Scala to Scala calls are
    still optimized.

2.  **full.** (available on Clang 3.8 or older)

    Inlines across Scala/C boundary using legacy FullLTO mode.

3.  **thin.** (recommended on Clang 3.9 or newer)

    Inlines across Scala/C boundary using LLVM's latest [ThinLTO
    mode](https://clang.llvm.org/docs/ThinLTO.html). Offers both better
    compilation speed and better runtime performance of the generated
    code than the legacy FullLTO mode.

## Packed relocations

On Linux, position independent executables carry a dynamic relocation
for every pointer in static data. Packing them in the compact `RELR`
format makes binaries noticeably smaller, in any compilation mode:

``` scala
nativeConfig ~= { c =>
  c.withLinkingOptions(_ :+ "-Wl,-z,pack-relative-relocs")
}
```

It needs a linker that supports it, e.g. lld 15 or newer, and the
program then fails to start on glibc older than 2.36 with
`` version `GLIBC_ABI_DT_RELR' not found ``.

## Cross compilation using target triple

The target triple can be set to allow cross compilation (introduced in
0.4.0). Use the following approach in `sbt` to set the
target triple:

``` scala
nativeConfig ~= { _.withTargetTriple("x86_64-apple-macosx10.14.0") }
```

When no target triple is set, the target platform is taken from a
`-target <triple>` or `--target=<triple>` compile option, else from the
default target of the configured clang, e.g. a `zig cc` wrapper.

you may create a few dedicated projects with different target triples.
If you have multiple project definitions for different macOS
architectures, eg:

``` scala
lazy val sandbox64 = project.in(file("sandbox"))
    .settings(nativeConfig ~= { _.withTargetTriple("arm64-apple-darwin20.6.0") })

lazy val sandboxM1 = project.in(file("sandbox"))
    .settings(nativeConfig ~= { _.withTargetTriple("x86_64-apple-darwin20.6.0") })
```

These project definitions allow to produce different binaries - one
dedicated for the `x86_64` platform and another one for
`arm64`. You may easily combine them to one so called fat
binary or universal binary via lipo:

``` sh
lipo -create sandbox64/target/scala-2.12/sandbox64-out sandboxM1/target/scala-2.12/sandboxM1-out -output sandbox-out
```

which produces `sandbox-out` that can be used at any
platform.

You may use [`FatELF](https://icculus.org/fatelf/) to build
fat binaries for Linux.

### Cross compilation to iOS, tvOS and watchOS

Select the platform using the target triple, for example:

``` scala
nativeConfig ~= { _.withTargetTriple("arm64-apple-ios16.0-simulator") }
```

These targets also need the headers and libraries of a dedicated Xcode SDK
instead of the ones of the host. The SDK is not discovered automatically,
set it explicitly using either the `SDKROOT` environment variable

``` sh
SDKROOT="$(xcrun --sdk iphonesimulator --show-sdk-path)" sbt nativeLink
```

or the compile and linking options:

``` scala
nativeConfig ~= { c =>
  val sysroot = Seq("-isysroot", "/path/to/iPhoneSimulator.sdk")
  c.withTargetTriple("arm64-apple-ios16.0-simulator")
    .withCompileOptions(_ ++ sysroot)
    .withLinkingOptions(_ ++ sysroot)
}
```

### Running binaries using a custom launcher

The `run` and `test` tasks execute the built binary directly. Set the
`SCALANATIVE_TARGET_RUNNER` environment variable to execute it using a
different command instead. The command is delimited by whitespaces, the
path of the binary and its arguments are appended to it:

``` sh
SCALANATIVE_TARGET_RUNNER="qemu-aarch64-static -L /usr/aarch64-linux-gnu" sbt test
```

It allows to:

-   run binaries built for a different platform, e.g. using an emulator
    or a launcher spawning the process in the iOS simulator,
-   wrap the binary with additional tools, e.g. `valgrind`, a profiler
    or a debugger running in batch mode.

The command needs to preserve the standard streams and the exit code of
the binary. Tests communicate with sbt using a local socket, the wrapped
binary needs to be able to connect to the host.

If it cannot, e.g. on another machine or in a virtual machine, copy the test
binary there and run its tests without sbt:

``` sh
./my-project-test                              # all tests
./my-project-test '*StringTest'                # selected classes
./my-project-test --list                       # names of the test classes
./my-project-test --test-arg=-oD               # argument for all test frameworks
./my-project-test --framework-arg=scalatest=-oD   # only for one of them
./my-project-test --help                       # all options
```

It finds the same frameworks and test classes as sbt, except that:

-   settings like `testOptions` or `testFrameworks` are not used,
-   non-abstract test classes from libraries are included,
-   tests added using `definedTests` are not found,
-   annotated tests are found only for JUnit.

Test classes run in parallel, on as many threads as there are CPUs. All of them
share one process, unlike in sbt, so use `--jobs=1` if they depend on global state.
Binaries built with multithreading disabled always run one class at a time.

Messages of test frameworks at the `info` level and above are printed by default,
some frameworks report also passed tests this way. Use `--log-level=warn` to print
less, the summary is always printed. Use `--log-level=debug` to see when each
class starts and finishes, e.g. to find the one that crashed. Set the `NO_COLOR`
environment variable to disable colors.

(sbt_build_target)=
## Build target

Setting build target allows you to specify to what type of object your
project should be linked to. As an example, to link it as dynamic
library use the following command:

``` scala
nativeConfig ~= { _.withBuildTarget(BuildTarget.libraryDynamic) }
```

1.  **application** (default)

    Results in creating ready to use executable program.

2.  **libraryDynamic**

    Results in dynamic library being built based on entry point methods
    annotated with `@exported`, for details see
    [interop](./interop.md).

3.  **libraryStatic**

    > Results in building static library using the same semantincs as in
    > the libraryDynamic. Exported methods should handle exceptions, as
    > they might not be able to be catched in the program using static
    > library. Building static library requires LLVM 14 or newer.

(sbt_publishing)=
## Publishing

Scala Native supports sbt's standard workflow for the package
distribution:

1.  Compile your code.
2.  Generate a jar with all of the class files and NIR files.
3.  Publish the jar to
    [sonatype](https://github.com/xerial/sbt-sonatype),
    [bintray](https://github.com/sbt/sbt-bintray) or any other 3rd party
    hosting service.

Once the jar has been published, it can be resolved through sbt's
standard package resolution system.

(sbt_cross_compilation)=
## Cross compilation

[sbt-crossproject](https://github.com/portable-scala/sbt-crossproject)
is an sbt plugin that lets you cross-compile your projects against all
three major platforms in Scala: JVM, JavaScript via Scala.js, and native
via Scala Native. It is based on the original cross-project idea from
Scala.js and supports the same syntax for existing JVM/JavaScript
cross-projects. Please refer to the project's
[README](https://github.com/portable-scala/sbt-crossproject/blob/master/README.md)
for details.

Continue to [lang](./lang.md).
