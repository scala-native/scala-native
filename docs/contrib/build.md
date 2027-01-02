# Guide to the sbt build

This section gives some basic information and tips about the build
system. The `sbt` build system is quite complex and effectively brings
together all the components of Scala Native. The `build.sbt` file is at
the root of the project along with the sub-projects that make up the
system.

-   `project/Build.scala` defines the sub-projects
-   `project/Commands.scala` defines the custom commands such as
    `test-all`

## Build settings via environment variables

All build settings live in the `nativeConfig` task of the sbt plugin, a
`scala.scalanative.build.NativeConfig`. Its defaults for the garbage
collector, the build mode, LTO and the optimizer are read from
environment variables when `sbt` loads the build, so they can be changed
without editing any build file.

The garbage collector is selected with `SCALANATIVE_GC`. Scala Native has
a high performance Garbage Collector (GC) `immix`, which is the default,
its concurrent variant `commix`, and the `boehm` GC which can be used when
the supporting library is installed. The value `none` also exists for a
short running script or where memory is not an issue.

Scala Native uses Continuous integration (CI) to compile and test the
code on different platforms[^1] and using different garbage
collectors[^2], which are selected with this variable.

```shell
$ export SCALANATIVE_GC=commix
$ sbt
> show sandbox3/nativeConfig
```

The value is read again whenever `sbt` is restarted or `reload` is called
at the `sbt` prompt. Run `unset SCALANATIVE_GC` at the command line and
restart `sbt` to go back to the default.

The build mode is controlled via the `SCALANATIVE_MODE` environment
variable. The default mode, `debug` is designed to optimize but compile
fast whereas the `release` mode performs additional optimizations and
takes longer to compile. The `release-fast` mode builds faster, performs
less optimizations, but may perform better than `release`. The
`release-size` mode optimizes for reduced size.

Link-time optimization is controlled via the `SCALANATIVE_LTO`
environment variable. Valid values are `none`, `thin` and `full`.

The Interflow optimizer is controlled via the `SCALANATIVE_OPTIMIZE`
environment variable. Valid values are `true` and `false`. The default
value is `true`.

Code generation writes LLVM bitcode (`.bc`), which every newer LLVM release
reads. To get textual IR (`.ll`) instead, e.g. to read the generated code, set
the `SCALANATIVE_EMIT_TEXTUAL_IR` environment variable to `true`, or use
`nativeConfig ~= { _.withEmitTextualIR(true) }`.

The path to used include and library dirs is controlled via environment
variables the `SCALANATIVE_INCLUDE_DIRS` and
`SCALANATIVE_LIB_DIRS`.

Extra compiler and linker flags, separated by whitespace or semicolons, are
appended to the defaults from `SCALANATIVE_COMPILE_OPTIONS` and
`SCALANATIVE_LINKING_OPTIONS`. Windows CI uses the latter to link zlib, see
[zlib on Windows](../user/setup.md#zlib-on-windows).

The settings of the selected garbage collector, e.g. `GC_MAXIMUM_HEAP_SIZE`
or `SCALANATIVE_GC_LOG_LEVEL`, are also read from the environment when
building, unless they are defined in the `GarbageCollectorConfig` of
`nativeConfig`. They are described in the
[runtime settings](../user/runtime.md) of the user guide.

## Changing `nativeConfig` via `sbt`

There are no separate sbt settings for the GC or the build mode, they are
changed by updating `nativeConfig`. The config is only used during the
link phase of the Scala Native compiler so it can be applied to one or
all the Scala Native projects that use the `sbtScalaNative` plugin. This
is an example to only change the GC of the `sandbox`.

``` text
$ sbt
> show sandbox3/nativeConfig
> set sandbox3/nativeConfig ~= { _.withGC(scala.scalanative.build.GC.none) }
> show sandbox3/nativeConfig
> sandbox3/run
```

The following shows how to set the GC on all the projects. A change made
for a single project, like the one above, is applied on top of it, run
`session clear` first to drop such changes.

``` text
> set ThisBuild / nativeConfig ~= { _.withGC(scala.scalanative.build.GC.immix) }
```

The same process works for the other settings, e.g.
`_.withMode(scala.scalanative.build.Mode.releaseFast)` for the build mode
or `_.withGarbageCollectorConfig(_.withMaxHeapSize(1.gb))` for the
settings of the garbage collector. To keep a local change across `sbt`
restarts put it in an untracked `.sbt` file in the root of the
repository. See the [sbt settings](../user/sbt.md) of the user guide for
the scopes of `nativeConfig`.

## Organization of the build

The build has roughly five groups of sub-projects as follows:

1.  The compiler plugin, which generates NIR files. It is used in all
    the Scala Native artifacts in the build, with
    `.dependsOn(nscplugin % "plugin")`. This is a JVM project.

    -   `nscplugin`

2.  The Scala Native core libraries. Those are core artifacts which the
    sbt plugin adds to the `Compile` configuration of all Scala Native
    projects. The libraries in this group are themselves Scala Native
    projects. Projects further in the list depend on projects before
    them.

    -   `nativelib`
    -   `clib`
    -   `posixlib`
    -   `javalib`
    -   `auxlib`
    -   `scalalib`

3.  The Scala Native sbt plugin and its dependencies (directory names
    are in parentheses). These are JVM projects.

    -   `sbtScalaNative (sbt-scala-native)`
    -   `tools`
    -   `nir`, `util`
    -   `testRunner (test-runner)`

4.  The Scala Native test interface and its dependencies. The sbt plugin
    adds them to the `Test` configuration of all Scala Native projects.
    These are Scala Native projects.

    -   `testInterface (test-interface)`
    -   `testInterfaceSbtDefs (test-interface-sbt-defs)`

5.  Tests and benchmarks (no dependencies on each other).

    -   `tests (unit-tests)` (Scala Native project)
    -   `tools` This has tests within the project (JVM project)
    -   `(scripted-tests)` (JVM project)

6.  External tests and its dependencies. Sources of these tests are not
    stored in this project, but fetched from external sources, e.g.:
    Scala compiler repository. Sources in this project define interface
    used by Scala Native and tests filters.

    > -   `scalaPartest (scala-partest)` (JVM project, uses Scala Native
    >     artifacts)
    > -   `scalaPartestRuntime (scala-partest-runtime)` (Scala native
    >     project)
    > -   `scalaPartestTests (scala-partest-tests)` (JVM project)
    > -   `scalaPartestJunitTests (scala-partest-junit-tests)` (Scala
    >     Native project)

    They are defined for Scala 2.13 and 3, and test only the latest
    supported version of the compiler. Each of the `2.13` and `3`
    resource directories lists the disabled tests and overrides the
    expected outputs. The version of Scala they were prepared for is
    recorded in `scala-version.txt` in `scala-partest-tests`, partests
    fail if it differs from the version used by the build. After adding a
    new Scala version, update it, fetch the sources using
    `sbt "scalaPartest2_13/fetchScalaSource; scalaPartest3/fetchScalaSource"`
    and review the disabled tests:
    `scala-cli scripts/partest-check-files.scala` finds the ones which no
    longer exist, `scalaPartestTests2_13/testOnly -- --denylisted` and
    `scalaPartestTests3/testOnly -- -Dscalanative.partest.selection=denylisted`
    run only the disabled tests. JUnit tests are disabled in
    `scala-partest-junit-tests/src/test/resources`: whole files are not
    compiled, single methods (`<file>#<method>`) are compiled but not run.
    To check them remove their entries and run
    `scalaPartestJunitTests2_13/test` or `scalaPartestJunitTests3/test`.

7.  JUnit plugin, its tests and dependencies. Following sources define
    JUnit compiler for Scala Native and its runtime, as well as
    compliance tests and internal stubs.

    > -   `junitPlugin (junit-plugin)`
    > -   `junitRuntime (junit-runtime)`
    > -   `junitTestOutputsJVM (junit-test/jvm)`
    > -   `junitTestOutputsNative (junit-test/native)`
    > -   `junitAsyncJVM (junit-async/jvm)`
    > -   `junitAsyncNative (junit-async/native)`

Apart from those mentioned sub-projects it is possible to notice
project-like directory `testInterfaceCommon (test-interface-common)`.
Its content is shared as unmanaged source dependency between JVM and
Native sides of test interface.

## Working with scalalib overrides

Scalalib project does not introduce any new classes but provides
overrides for the existing Scala standard library. Some of these
overrides exist to improve the performance of Scala Native, e.g. by
explicit inlining of some methods. When running
`scalalib/compile` it will automatically use existing
`*.scala` files defined in `overrides`
directories. To reduce the number of changes between overrides and
original Scala sources, we have introduced a patching mechanism. Each
file defined with the name `*.scala.patch` contains
generated patch, which would be applied onto source defined for the
current Scala version inside its standard library. In case
`overrides*` directory contains both `*.scala`
file and its corresponding patch file, only `*.scala` file
would be added to the compilation sources.

To operate with patches it is recommended to use ScalaCLI script
`scripts/scalalib-patch-tool.sc`. It takes 2 mandatory
arguments: command to use and Scala version. There are currently 3
supported commands defined:

- `recreate` - creates `*.scala` files based on original sources with applied patches corresponding to
their name
- `create` - creates `*.scala.patch` files from defined `*.scala` files in overrides directory with
corresponding name;
- `prune` - deletes all `*.scala` files which does not have corresponding `*.scala.patch` file

e.g. `scala-cli scripts/scalalib-patch-tool.sc -- recreate 2.13.10`

Each of these commands is applied to all files defined in the overrides
directory. By default override directory is selected based on the used
scala version, if it's not the present script will try to use directory
with corresponding Scala binary version, or it would try to use Scala
epoch version or `overrides` directory. If none of these
directories exists it will fail. It is also possible to define
explicitly overrides directory to use by passing it as the third
argument to the script.

## Continuous integration

All tests start from the `CI` workflow (`.github/workflows/ci.yml`). Pull
requests first run a quick gate: compilation for Scala 2.12, 2.13 and 3, the
runtime tests in the default configuration and MiMa checks. Platform tests
start once the gate passes and are selected from the modified paths, see
`scripts/ci/plan.scala`. Draft pull requests run only the gate.

Add a marker to the pull request description, or the matching label, to run
more tests than the modified paths select:

| Marker | Label | Runs |
|--------|-------|------|
| `[test-extended]` | `ci:full` | every workflow extended, as the nightly run |
| `[test-toolchain]` | `ci:toolchain` | toolchain tests, also on Scala 2, cross compilation and runtime tests built with `zig cc` |
| `[test-linux]` | `ci:linux` | Linux runtime tests, also on Scala 2, runtime extension tests and other LLVM versions |
| `[test-gc]` | `ci:gc` | GC tests, also on macOS, Windows and the iOS simulator |
| `[test-macos]` | `ci:macos` | macOS tests, also on Scala 2, runtime extension tests and other LLVM versions |
| `[test-windows]` | `ci:windows` | Windows tests, also on Scala 2, runtime extension tests and other LLVM versions |
| `[test-apple]` | `ci:apple` | iOS and other Apple platforms, also builds for more targets |
| `[test-multiarch]` | `ci:multiarch` | cross-compiled Linux (riscv64, x86, ARMv6, ARMv7) |
| `[test-bsd]` | `ci:bsd` | FreeBSD and NetBSD |
| `[test-termux]` | `ci:termux` | Termux (Android ARM64) |
| `[test-sbt-plugin]` | `ci:sbt-plugin` | sbt plugin scripted tests, also platform-specific ones |
| `[test-partest]` | `ci:partest` | all partests |

A marker runs its workflow at the extended level, every job it has. Markers
can be combined, e.g. `[test-bsd] [test-termux]`, and are ignored on draft
pull requests. The full set of tests also runs every night on `main`.

`CI OK` is the only required check. Each CI job runs an sbt command that can
be used locally, e.g. `test-runtime 3`, `test-gc 3`, `test-tools 3`,
`test-tools-native 3`, `test-mima 3` or `test-scripted 3 runtime/*`.

The next section has more build and development information for those
wanting to work on [compiler](./compiler.md).

[^1]: <http://www.scala-native.org/en/latest/user/setup.html>

[^2]: <http://www.scala-native.org/en/latest/user/sbt.html>
