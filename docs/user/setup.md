# Environment setup

Following documentation uses [sbt](https://www.scala-sbt.org/) build tool.
Other build tools that support Scala Native are:
- [scala-cli](https://scala-cli.virtuslab.org/install/#scala-native)
- [Mill](https://mill-build.org/mill/scalalib/native-examples.html)
- [Gradle](https://gradle.org) with [Scala Native / Scala.js plugin](https://github.com/dubinsky/scalajs-gradle)


Scala Native has the following build dependencies:

-   Java 8 or newer
-   sbt 1.5.8 or newer
-   LLVM/Clang 15 or newer (the latest release is recommended; versions older than 17 are deprecated)

And following completely optional runtime library dependencies:

-   Boehm GC 7.6.0 (optional)
-   zlib 1.2.8 or newer (optional)

These are only required if you use the corresponding feature.

## Installing sbt

**macOS, Linux, and Windows**

Please refer to [this
link](https://www.scala-sbt.org/release/docs/Setup.html) for
instructions for your operating system.

**FreeBSD**

``` shell
pkg install sbt
```

**OpenBSD**

``` shell
pkg_add sbt
```

**NetBSD**

``` shell
pkg_add scala-sbt
```

## Installing clang and runtime dependencies

Scala Native requires Clang, which is part of the
[LLVM](https://llvm.org) toolchain. LLVM/Clang 15 is the minimum supported
version, and LLVM/Clang 18 is the default version used in Linux CI. We recommend
using the latest LLVM/Clang release. Versions older than 17 are deprecated
and may cause issues with continuations.

Scala Native uses the
[Immix](https://www.cs.utexas.edu/users/speedway/DaCapo/papers/immix-pldi-2008.pdf)
garbage collector by default. You can use the
[Boehm](https://github.com/ivmai/bdwgc) garbage collector instead. If
you chose to use that alternate garbage collector both the native
library and header files must be provided at build time.

If you use classes from the `java.util.zip` for compression
zlib needs to be installed.

*Note:* Some package managers provide the library header files in separate
`-dev` packages.

Here are install instructions for a number of operating systems Scala
Native has been used with:

**macOS**

``` shell
brew install llvm
brew install bdw-gc # optional
```

*Note 1:* Xcode should work as an alternative if preferred:
<https://apps.apple.com/us/app/xcode/id497799835>

*Note 2:* A version of zlib that is sufficiently recent comes with the
installation of macOS.

**Ubuntu**

``` shell
sudo apt install clang libstdc++-12-dev
sudo apt install libgc-dev # optional
```

**Arch Linux**

``` shell
sudo pacman -S llvm clang
sudo pacman -S gc # optional
```

*Note:* A version of zlib that is sufficiently recent comes with the
installation of Arch Linux.

**Fedora 33**

``` shell
sudo dnf install llvm clang
sudo dnf groupinstall "Development Tools"
sudo dnf install gc-devel zlib-devel # both optional
```

**FreeBSD 12.4 and later**

*Note 1:* Only AMD64 and ARM64 architectures are supported.

*Note 2:* Sufficiently recent versions of llvm and zlib come with the
installation of FreeBSD.

``` shell
pkg install boehm-gc # optional
```

*Note 3:* Using the boehm GC with multi-threaded binaries doesn't work
out-of-the-box yet.

**OpenBSD 7.5 and later**

*Note 1:* OpenBSD support is experimental and limited to only AMD64
architecture.

``` shell
pkg_add boehm-gc # optional
```

**NetBSD 9.3 and later**

*Note 1:* NetBSD support is experimental and limited to only AMD64
architecture.

``` shell
pkg_add clang
pkg_add boehm-gc # optional
```

**Nix/NixOS**

``` shell
wget https://raw.githubusercontent.com/scala-native/scala-native/main/scripts/scala-native.nix
nix-shell scala-native.nix -A clangEnv
```

**Termux (Android)**

*Note 1:* Supported on ARM64 devices running Android 9 (API 28) or later.

Install the required packages in Termux:

``` shell
pkg install clang openjdk-21 which zlib libandroid-posix-semaphore libandroid-wordexp
```

Add these settings to your `build.sbt`:

``` scala
nativeConfig ~= { config =>
  config
    .withTargetTriple("aarch64-unknown-linux-android28")
    .withLinkingOptions(_ ++ Seq("-landroid-posix-semaphore", "-landroid-wordexp"))
}
```

*Note 2:* Android's Bionic C library does not provide named POSIX semaphores or word expansion. `libandroid-posix-semaphore` and `libandroid-wordexp` provide these features.

*Note 3:* Bionic does not support POSIX thread cancellation or monetary formatting.

### Windows (x64)

Corporate environments and Windows policies can affect the method used
to set up your environment. The following procedure involves downloading
installers and running the installers using Powershell (Administrative)
to avoid some of these issues. If you have full access to your machine
then you can install using your favorite method.
[Chocolatey](https://chocolatey.org/) or [Scoop](https://scoop.sh/) can
be substituted as needed or desired and are also mentioned above in the
installing [sbt](./sbt.md) documentation.

1.  Download and install Visual Studio 2022 or newer (Community or
    Build Tools)

<https://visualstudio.microsoft.com/>

You may install it via the command line if needed.

``` powershell
> .\vs_community.exe
```

Select the *Workloads* tab and then *Desktop development with C++*
checkbox. The defaults (the x64 MSVC build tools and a Windows SDK) are
fine. They provide the linker, the C/C++ runtime and the Windows import
libraries used by clang.

```{figure} vs-install.png
:alt: visual studio install

Visual Studio install dialog showing options.
```

2.  Download and install LLVM

<https://github.com/llvm/llvm-project/releases>

Select an `LLVM-<version>-win64.exe` installer (LLVM 17 or newer).
Digital signatures are provided.

You may also install LLVM via the command line, and if needed, install
it into your `C:\Users\<login>\AppData\Local` directory. The
installer will add *LLVM* and the associated directories and files.

``` powershell
> .\LLVM-<version>-win64.exe
```

3.  Add the binary location to your PATH

Using the install path above, you would add the following:

``` powershell
C:\Users\<login>\AppData\Local\LLVM\bin
```

4.  Check the target of clang

``` powershell
> clang -dumpmachine
x86_64-pc-windows-msvc
```

Scala Native supports only 64-bit Windows targets. The *C++ Clang tools
for Windows* component of Visual Studio can be used instead of a
standalone LLVM, but the clang in `VC\Tools\Llvm\bin` (also the one found
first in a *Developer Command Prompt*) defaults to the 32-bit
`i686-pc-windows-msvc` target. Prefer the one in `VC\Tools\Llvm\x64\bin`.
When no `targetTriple` is configured and clang defaults to 32-bit
Windows, Scala Native builds for the host architecture
(`x86_64-pc-windows-msvc`) instead. An explicitly configured 32-bit
Windows target triple is rejected, because Scala Native does not emit the
`__stdcall` calling convention used by the 32-bit Win32 API.

If you use `java.util.zip`, see [zlib on Windows](#zlib-on-windows).

### Windows on ARM64 (WoA)

Use native ARM64 versions of the JDK, LLVM and native dependencies:

1. Install an ARM64 JDK, such as
   [Microsoft Build of OpenJDK](https://learn.microsoft.com/java/openjdk/).
2. Install the Windows ARM64 LLVM package (`LLVM-<version>-woa64.exe`) from the
   [LLVM releases](https://github.com/llvm/llvm-project/releases).
   Add its `bin` directory to `PATH`, or set `LLVM_BIN` to that directory.
   Verify that `clang -dumpmachine` reports `aarch64-pc-windows-msvc`.
3. Install [sbt using its Windows installer](https://www.scala-sbt.org/download.html).
4. Install Visual Studio 2022 Build Tools with the *Desktop development with C++*
   workload, **MSVC v143 C++ ARM64 build tools**, and a Windows 11 SDK.
   Run the installer from a native ARM64 PowerShell session.
5. Build native dependencies with the `arm64-windows-static` vcpkg triplet:

   ```powershell
   $env:VCPKG_DEFAULT_HOST_TRIPLET = "arm64-windows"
   vcpkg install bdwgc zlib --triplet=arm64-windows-static
   ```

Set `SCALANATIVE_INCLUDE_DIRS` and `SCALANATIVE_LIB_DIRS` to the `include` and
`lib` directories under `<vcpkg>/installed/arm64-windows-static`.

For repository builds and setup helpers, see
[Windows on ARM64 contributor setup](../contrib/build-setup.md#windows-on-arm64).

### zlib on Windows

Scala Native does not link zlib automatically on Windows, because its library
name depends on how zlib was built. If your program uses `java.util.zip`, pass
the matching library to the linker. For the vcpkg `*-windows-static` triplets
it is `libzs.lib` (zlib 1.4+), `zs.lib` (zlib 1.3.2) or `zlib.lib` (older):

``` scala
nativeConfig ~= { _.withLinkingOptions(_ :+ "-llibzs") }
```

Alternatively, set the `SCALANATIVE_LINKING_OPTIONS` environment variable
(e.g. to `-llibzs`); its flags, separated by whitespace or semicolons, are
added to the default linking options.

Continue to [sbt](./sbt.md).
