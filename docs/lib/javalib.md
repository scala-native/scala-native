# Java Standard Library

Scala Native includes a subset of the JDK core libraries reimplemented
in Scala.

Third-party libraries, like `scala-java-time` and `scala-java-locales`,
provide more complete implementations for some JDK packages.

## Included JDK Implementation

For list of currently supported Java Standard Library types and methods refer to [scaladoc
package](https://javadoc.io/doc/org.scala-native/javalib_native0.5_3/latest/index.html) or consult
[javalib sources](https://github.com/scala-native/scala-native/tree/main/javalib/src/main/scala/java) for
details.

## `java.time`

[scala-java-time](https://github.com/cquiroz/scala-java-time) provides a native, JVM and JS implementation of
the `java.time` packages

[sjavatime](https://github.com/ekrich/sjavatime) provides a native and JS implementation of the `java.time`
API. While not yet as full features as `scala-java-time` this is useful if a minimal implementation is
required.

The full timezone database required for `java.time` can be too large for some applications. The
[sbt-tzdb](https://github.com/cquiroz/sbt-tzdb) `sbt` plugin can  build a custom version of tzdb, which has
the minimal data your application needs; reducing the size of the application.

## `java.util.Locale`

[scala-java-locales](https://github.com/cquiroz/scala-java-locales) provides a native, JVM and JS
implementation of `java.util.Locale`

## Message digests (`java.security`)

`MessageDigest.getInstance` always finds these algorithms: `MD5`, `SHA-1`,
`SHA-224`, `SHA-256`, `SHA-384`, `SHA-512`, `SHA-512/224` and `SHA-512/256`. The
aliases and object identifiers which the JDK accepts work too. SHA-3, SHAKE and
MD2 are not included.

There are known ways to create collisions of MD5 and SHA-1. Use them only where
an existing format or protocol requires it.

SHA-1 and SHA-2 use instructions of the CPU where it has them: all of them on
AArch64, SHA-1, SHA-224 and SHA-256 on x86-64. See
[CPU features](../user/cpu-features.md) for how the CPU is checked.

Differences from the JDK:

-   These digests do not belong to any provider: `getProvider()` returns `null`,
    and there is no provider named `SUN`.
-   They come before the installed providers. A provider with its own `SHA-256`
    is used only when it is passed to `getInstance`, by its name or as an
    object.

Other algorithms can come from a `java.security.Provider`, installed with
`Security.addProvider` or found as a [service](service_providers):

``` scala
nativeConfig ~= { config =>
  config.withServiceProviders(
    config.serviceProviders +
      ("java.security.Provider" -> Seq("com.example.MyProvider"))
  )
}
```

The provider adds a `Provider.Service` for each algorithm with `putService`. Its
`newInstance` method should be overridden to create the implementation, a
`MessageDigest` or a `MessageDigestSpi`:

``` scala
class MyProvider extends Provider("MyProvider", "1.0", "My digests") {
  putService(
    new Provider.Service(
      this, "MessageDigest", "MY-HASH", "com.example.MyHash", null, null
    ) {
      override def newInstance(parameter: Object): Object = new MyHash()
    }
  )
}
```

Algorithms which a provider registers as properties, with
`put("MessageDigest.MY-HASH", "com.example.MyHash")`, are not found.
`Security` has no security properties and no filters of providers.

## Regular expressions (java.util.regex)

Scala Native implements `java.util.regex`-compatible API
using [Google's RE2 library](https://github.com/google/re2). RE2 is not
a drop-in replacement for `java.util.regex` but handles most
common cases well.

Some notes on the implementation:

1.  The included RE2 implements a Unicode version lower than the version
    used in the Scala Native Character class (>= 7.0.0). The RE2
    Unicode version is in the 6.n range. For reference, Java 8 released
    with Unicode 6.2.0.

    The RE2 implemented may not match codepoints added or changed in
    later Unicode versions. Similarly, there may be slight differences
    for Unicode codepoints with high numeric value between values used
    by RE2 and those used by the Character class.

2.  This implementation of RE2 does not support:

    -   Boundary matchers: `\G`
    -   Possessive quantifiers: `X?+`, `X*+`, `X++`, `X{n}+`, `X{n,}+`,
        `X{n,m}+`
    -   Lookahead and lookbehind: `(?=X)`, `(?!X)`, `(?<=X)`, `(?<!X)`
    -   Atomic groups: `(?>X)`
    -   Backreferences: `\n`, `\k<name>`
    -   Options
        -   CANON_EQ
        -   UNICODE_CASE
        -   UNICODE_CHARACTER_CLASS
    -   Patterns to match a Unicode binary property, such as
        `\p{isAlphabetic}` for a codepoint with the \'alphabetic\'
        property, are not supported. Often another pattern `\p{isAlpha}`
        may be used instead, `\p{isAlpha}` in this case.

    Possessive quantifiers, lookaround, atomic groups and backreferences
    need backtracking, which RE2 avoids to guarantee linear-time
    matching. Patterns using them fail with a `PatternSyntaxException`
    naming the unsupported construct. One exception: a backslash followed
    by two or more octal digits, such as `\12`, is read as an octal
    escape, so a pattern like `(a)\12` compiles but does not match what
    it matches on the JVM, where `\12` is a backreference.

    Some supported constructs differ from the JVM in corner cases:

    -   The linebreak matcher `\R` is exactly
        `(?:\r\n|[\n\x0B\f\r\x85\u2028\u2029])`. On the JVM a
        quantified `\R` does not give back half of a `\r\n` it matched,
        so `\R{2}` and `\R?\n` match `"\r\n"` on Scala Native but not
        on the JVM.
    -   Character class unions `[a-d[m-p]]` and intersections
        `[a-z&&[^aeiou]]` follow Java 9 and later: a leading `^` negates
        the whole class, including nested classes. `&&` is always the
        intersection operator, the JVM reads three of them in a row,
        as in `[a&&&b]`, differently. Scala Native 0.5.13 and earlier
        read an unescaped `[` and `&&` inside a class as literals, such
        patterns now need `\[` and `\&\&`.
    -   With `COMMENTS` or `(?x)` whitespace and comments are ignored
        between the tokens of a pattern, but not inside `(?`, a group
        name or an escape: `\x 41` and `( ?<name>a)` are errors, the JVM
        accepts them.
    -   A `{` that does not start a valid repetition, as in `a{x` or,
        with `COMMENTS`, `a{ 2}`, is a literal. The JVM rejects such
        patterns.

3.  The reference Java 8 regex package does not support certain commonly
    used Perl expressions supported by this implementation of RE2. For
    example, for named capture groups Java uses the expression
    `(?<foo>)` while Perl uses the expression `(?P<foo>)`.

    Scala Native java.util.regex methods accept both forms. This
    extension is intended to useful but is not strictly Java 8
    compliant. Not all RE2 Perl expressions may be exposed in this way.

4.  The following Matcher methods have a minimal implementation:

    -   `Matcher.hasAnchoringBounds()` - always return true.

    -   `Matcher.hasTransparentBounds()` - always throws
        `UnsupportedOperationException` because RE2 does not support
        lookaheads.

    -   `Matcher.hitEnd()` - always throws `UnsupportedOperationException`.

    -   `Matcher.region(int, int)`

    -   `Matcher.regionEnd()`

    -   `Matcher.regionStart()`

    -   `Matcher.requireEnd()` - always throws
        `UnsupportedOperationException`.

    -   `Matcher.useAnchoringBounds(boolean)` - always throws `UnsupportedOperationException`

    -   `Matcher.useTransparentBounds(boolean)` - always throws
        `UnsupportedOperationException` because RE2 does not support
        lookaheads.

5.  Scala Native 0.3.8 required POSIX patterns to have the form
    `[[:alpha:]]`. Now the Java standard form `\p{Alpha}` is accepted
    and the former variant pattern is not. This improves compatibility
    with Java but, regrettably, may require code changes when upgrading
    from Scala Native 0.3.8.

## Embedding Resources

In Scala Native, resources are implemented via embedding a resource in a
resulting binary file. They are available with
`Class.getResourceAsStream` and with `getResource`, `getResources` and
`getResourceAsStream` of `ClassLoader`. For that to work, you have to
specify an additional NativeConfig option:

``` scala
nativeConfig ~= {
  _.withEmbedResources(true)
}
```

This will include the resource files found on the classpath in the
resulting binary file.

Also, you can specify which resources would be embedded in an executable
using include or exclude glob pattern. By default, scala-native will
include all the files in the classpath, and exclude none (there are some
exceptions for files such as `.class`, see below). By specifying the
include patterns, only the files matching the include patterns will be
included. This can be useful for reducing the size of your executables.

The example below will include all the text and png files in the
classpath, while excluding the rootdoc.txt file.

``` scala
nativeConfig ~= {
  _.withEmbedResources(true)
    .withResourceIncludePatterns(Seq("**.txt", "**.png"))
    .withResourceExcludePatterns(Seq("rootdoc.txt"))
}
```

Also, note that this featuer is using Java's PathMatcher, which behave
a bit different from the posix glob.
<https://docs.oracle.com/javase/tutorial/essential/io/find.html>

Please note that files with following extensions cannot be embedded and
used as a resource:

`".class", ".tasty", ".nir", ".scala", ".java", ".jar"`

This is to avoid unnecesarily embedding source files. If necessary,
please consider using a different file extension for embedding. Files
found in the `resources/scala-native` directory will not be embedded as
well. It is recommended to add the ".c" and ".h" files there.

The binary does not contain the original files or jars, so the URLs of
resources are different than on the JVM: `resource:/path.ext` instead of
`file:` or `jar:file:`.

### Resources with the same path

Multiple classpath entries, for example two libraries, may contain a
resource with the same path. By default all copies are embedded and used
like on the JVM: `ClassLoader.getResources` returns all of them, while
`getResource` and `getResourceAsStream` use the first one on the
classpath.

This can be changed with a list of rules, each being a glob pattern and a
merge strategy. The first rule matching the path of the resource is used:

``` scala
import scala.scalanative.build._

nativeConfig ~= {
  _.withEmbedResources(true)
    .withResourceMergeStrategies(
      Seq(
        "reference.conf" -> ResourceMergeStrategy.concat,
        "version.txt" -> ResourceMergeStrategy.first,
        "**" -> ResourceMergeStrategy.deduplicate
      )
    )
}
```

| Strategy      | Embedded resource                                              |
| ------------- | -------------------------------------------------------------- |
| `keepAll`     | every copy (default)                                           |
| `first`       | the first copy on the classpath                                |
| `last`        | the last copy on the classpath                                 |
| `concat`      | one resource with the content of all copies in classpath order |
| `deduplicate` | one copy, the build fails if the contents are different        |

Use `concat` for libraries that merge a resource of every jar on the JVM,
such as `reference.conf`, but read only a single resource on Scala Native.

## Internet Protocol Version 6 (IPv6) Networking

IPv6 provides network features which are more efficient and gradually
replacing its worthy, but venerable, predecessor IPv4.

The Scala Native Java library now supports IPv6 as it is described in
the original [Java Networking IPv6 User
Guide](https://docs.oracle.com/javase/8/docs/technotes/guides/net/ipv6_guide/index.html/).
The design center is that a Scala Java Virtual Machine (JVM) program
using networking will run almost identically using Scala Native.

IPv6 will be used if any network interface on a system/node/host, other
than the loopback interface, is configured to enable IPv6. Otherwise,
IPv4 is used as before. Java has been using this approach for decades.

IPv6 sockets are dual-stack: Scala Native clears the `IPV6_V6ONLY` socket
option, so they also serve IPv4 peers through IPv4-mapped IPv6 addresses.
This matters on FreeBSD and NetBSD, where `net.inet6.ip6.v6only=1` is the
default. Systems which do not support dual-stack sockets at all, such as
OpenBSD, use IPv4.

Most people will not be able to determine if IPv6 or IPv4 is in use.
Networks experts will, by using specialist tools.

Scala Native checks and honors the two System Properties described in
the ipv6_guide above: `java.net.preferIPv4Stack` and
`java.net.preferIPv6Addresses`. This check is done once, when the
network is first used.

-   If there is ever a reason to use only IPv4, a program can set the
    `java.net.preferIPv4Stack` to `true` at runtime before the first use
    of the network. There is no way to accomplish this from the command
    line or environment.:

        System.setProperty("java.net.preferIPv6Addresses", "true")

(zip_file_system)=
## Zip file system (`jar:` URIs)

The Java standard library has a file system provider which presents the
contents of a zip or jar archive as a file system: the provider of the
`jar` URI scheme. Scala Native's javalib includes one,
`scala.scalanative.nio.fs.zip.ZipFileSystemProvider`. Like any other
service provider (see [below](service_providers)) it is linked only when
enabled in the configuration. It reads and writes entries with
`java.util.zip`, so a program which enables it links zlib (`libz`):

``` scala
nativeConfig ~= { _.withServiceProviders(
  Map(
    "java.nio.file.spi.FileSystemProvider" -> Seq(
      "scala.scalanative.nio.fs.zip.ZipFileSystemProvider")
  )
)}
```

Archives are then opened with the usual API:

``` scala
import java.net.URI
import java.nio.file.{FileSystems, Files, Paths}

val jar = Paths.get("lib/foo.jar")
val fs = FileSystems.newFileSystem(jar, null: ClassLoader)
try {
  val paths = Files.walk(fs.getPath("/"))
  try paths.forEach(println)
  finally paths.close()
} finally fs.close()

// Or by URI: the file system can then be found again by its URI
val uri = URI.create("jar:" + jar.toUri())
val byUri = FileSystems.newFileSystem(uri, new java.util.HashMap[String, Any]())
try {
  val manifest = Paths.get(URI.create(uri.toString + "!/META-INF/MANIFEST.MF"))
  println(Files.readString(manifest))
} finally byUri.close()
```

Supported:

-   Archives with a comment, with data before the first entry
    (self-extracting archives, offsets relative to the archive or to the
    file) and ZIP64 archives (more than 65,535 entries, sizes and offsets
    above 4 GiB).
-   Entries stored or compressed with deflate; their CRC is checked when
    an entry is read to its end, through a stream or through a channel
    which reads it in order from its start. Entries written with a data
    descriptor.
-   Entry names in UTF-8, with or without the language encoding flag.
    Archives with names which are not valid UTF-8, or with `.` or `..` name
    elements, are refused with a `ZipException`.
-   Paths, directory streams, `Files.walk`/`find`/`walkFileTree`, path
    matchers (`glob:` and `regex:`, case sensitive), the `basic` and `zip`
    attribute views (`size`, times, `compressedSize`, `crc`, `method`,
    `permissions` of entries made on Unix), a `FileStore` of type `zipfs`.
    The modification time comes from the extended timestamp extra field
    when present, else from the MS-DOS time in the default time zone.
-   The `accessMode` property (`readOnly` or `readWrite`), as documented
    for JDK 25.

Writing archives:

-   The `create` property (`"true"` or `true`) creates a missing archive.
    New entries are compressed with deflate, unless `noCompression` is true
    or `compressionMethod` is `STORED`.
-   Output streams, writable byte channels (`WRITE`, `APPEND`, `CREATE`,
    `CREATE_NEW`, `TRUNCATE_EXISTING`), `createFile`, `createDirectory`,
    `createDirectories`, `delete`, `copy` and `move` (inside an archive,
    between archives and with the default file system), setting times and
    `zip:permissions`. An entry written through a stream or a channel
    appears when the stream or the channel is closed; closing the file
    system closes the streams and channels still open, and the entries they
    were writing are not written. Of two streams or channels writing one
    entry, the one closed last wins. A directory which is not empty can not
    be moved or replaced.
-   A copy or a move which fails leaves no entry and no file of what it
    had read, and a move whose source can not be deleted (a read-only
    archive, a directory with entries) fails before its target changes. A
    move between two archives, or between an archive and a file, is
    complete only once the archives are closed: close the one moved to
    first, since a failure to write it does not bring back the source. A
    move between two archives whose source is written again while it is
    moved keeps that source and fails with a `FileSystemException`.
-   Changes are written when the file system is closed: the archive is
    written anew to a temporary file next to it, which then replaces it, so
    a failure while writing it leaves the old archive as it was. `close`
    can still throw after the replacement, when it fails to delete the
    temporary files of entries: the new archive is then in place. An
    archive without changes is not written. Entries which were not changed
    keep their data, names, times and extra fields, entries of a repeated
    name included; data before the archive and the archive's comment are
    kept, ZIP64 records are written where needed, and on Unix the archive
    keeps its file permissions, and its owner and group where the process
    may set them (else it gets those of a new temporary file, readable by
    its owner only); access control lists are not copied. An archive opened
    through a symbolic link is written where the link points. Only one
    file system should have an archive open for writing: what another one,
    or another program, writes to the file meanwhile is replaced.

The file system is read only (`ReadOnlyFileSystemException`) when the
archive is not writable or the `accessMode` property is `readOnly`.

In a `jar:` URI the archive ends at the first `!/`. The URIs made by
`Path.toUri` write a `!` of the archive's own path as `%21`, and a URI
written by hand has to do the same.

As on the JVM, `FileSystems.newFileSystem(path)` refuses a file which is
not an archive with a `ZipException` only when its name ends with `.zip`
or `.jar`. Other files and directories are left to the next installed
provider, and `ProviderNotFoundException` is thrown when none takes them.

Not supported: encrypted entries, compression methods other than stored
and deflated, the `releaseVersion` (multi-release jar) and
`enablePosixFileAttributes` properties, the `encoding` property (names are
UTF-8), `newFileChannel` on entries, `WatchService`, archives inside
archives.

(probe_content_type)=
## Content types of files

`java.nio.file.Files.probeContentType` asks these sources in order and
returns the first answer:

1.  the `java.nio.file.spi.FileTypeDetector` service providers enabled in
    the configuration (see [below](service_providers)),
2.  the system: on Windows the `Content Type` value which the registry
    holds for the extension (`HKEY_CLASSES_ROOT\.<ext>`), on other
    platforms `~/.mime.types` and then `/etc/mime.types`,
3.  `java.net.URLConnection.getFileNameMap`.

The system sources only use the name of the file, not its content. Like
on the JVM, the answer for an extension may differ between machines.

(service_providers)=
## Support for discovering service providers

Scala Native implements partial support for using the Java service
providers pattern. This includes using `java.util.ServiceLoader` to load
available implementations of a given interface.

### Step 1: Configure META-INF/services

Similarly to the JVM toolchain, the Scala Native toolchain will try to
discover implementations of services using
`META-INF/services/<fully-qualified-class-name>` files found in
resources of dependencies.

The example in "Step 2" below provides a custom
`java.nio.file.spi.FileSystemProvider` implementation called
`my.lib.MyCustomFileSystem`.

To use the custom implementation, the project's
`<projectRoot>/src/main/resources/META-INF/services/` directory must
contain a file called `java.nio.file.spi.FileSystemProvider`.

That file contains the line: `my.lib.MyCustomFileSystem`

The toolchain also reads such files in subdirectories of
`META-INF/services/`, for example
`META-INF/services/scala-native/java.nio.file.spi.FileSystemProvider`,
while a JVM reads only the files directly in `META-INF/services/`. A
library built for both the JVM and Scala Native can put its Scala
Native specific providers there, so that a JVM never tries to load
them. The javalib does so for its zip file system provider.

### Step 2: Configure Scala Native

Scala Native uses an ahead of time compilation model and requires
additional configuration. This allows loading only implementations
requested in the provided configuration.

A snippet to configure one local implementation for
"java.nio.file.spi.FileSystemProvider" and two for "MyServiceName"
looks like:

``` scala
/* The project defines a Map in a .sbt or .scala file. The Map
 * is then used to configure the available providers.
 *
 * The entries of this map have the general form:
 *  "<ServiceName>" -> Seq("<ServiceProviderClassName>")
 *
 * If additional implementations are to be defined, this becomes:
 *  "<ServiceName>" -> Seq("<ServiceProviderClassName_1>",
 *                         "<ServiceProviderClassName_2>")
 *
 * The first entry below is a better model than the second.
 * The names in the second entry are simplified for demonstration.
 * More fully qualified names would be used in real world code.
 */

nativeConfig ~= { _.withServiceProviders(
  Map(
    "java.nio.file.spi.FileSystemProvider" -> Seq(
    "my.lib.MyCustomFileSystem"),
    "MyServiceName" -> Seq(
    "MyImplementation1",
    "foo.bar.MyOtherImplementation")
 )
)}
```

When linking the project, all providers of service referenced by
`java.util.ServiceLoader.load` that were reached from any entrypoint
will be enlisted.

These providers will report one of the five status values:

-   `Loaded` - this provider was allowed by the config and found on the
    classpath. It would be available at runtime.
-   `Available` - this provider was found on classpath, but it was not
    enlisted in the config. It would not be available at runtime.
-   `UnknownConfigEntry` - provider enlisted in config was not found on
    classpath. It might suggest typo in configuration or in
    `META-INF/servies` file.
-   `NotFoundOnClasspath` - given provider was found both in config and
    in `META-INF/services` file, but it was not found on classpath. It
    might suggest that given provider was not cross-compiled for Scala
    Native.
-   `NoProviders` - status assigned for services without any available
    implementations found on classpath and without config entries

Continue to [libc](./libc.md).
