# Command line interface

The `scala-native-cli` artifact links NIR into a native binary from the
command line. It is meant for tools building on Scala Native, such as
[scala-cli](https://scala-cli.virtuslab.org); for regular projects use the
[sbt plugin](./sbt.md) instead.

It is published as `org.scala-native:scala-native-cli_<scala-binary-version>`
with the same version as Scala Native and provides two entry points:

* `scala.scalanative.cli.ScalaNativeLd` (`scala-native-ld`) links and
  optimizes NIR found on the classpath into an executable or a library.
* `scala.scalanative.cli.ScalaNativeP` (`scala-native-p`) prints NIR of
  the given classes or `.nir` files.

The classpath is passed as positional arguments:

    scala-native-ld --main Main --outpath app <classpath entries...>

Use `--help` to list the options supported by a given version. Options are
only ever added, flags accepted by earlier releases keep working.

The linker logs only errors by default, each `-v` increases the verbosity.
