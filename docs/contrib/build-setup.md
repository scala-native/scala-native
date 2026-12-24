# Build Environment Setup

## Requirements

-   Java 8 or newer
-   LLVM/Clang 16 or newer
-   sbt

## Windows

Install Visual Studio and LLVM as described in
[Environment setup — Windows (x64)](../user/setup.md#windows-x64).

Configure Git before cloning so sources keep their line endings, Scala library
patches keep their symbolic links and long file names can be created:

```powershell
git config --global core.autocrlf false
git config --global core.symlinks true
git config --global core.longpaths true
```

Enable [Developer Mode](https://learn.microsoft.com/windows/apps/get-started/enable-your-device-for-development)
or clone from an elevated shell to allow Git to create symbolic links.

If the build fails with `Cannot apply patch for ...`, the patches were checked
out with CRLF line endings or as text files containing the path of the link
target. Change the settings above and check the patches out again. This discards
local changes in `scalalib`:

```powershell
Remove-Item -Recurse scalalib
git checkout -- scalalib
```

If the clone fails with `Filename too long`, set `core.longpaths` or clone into
a shorter path.

### Native dependencies

The runtime tests use `java.util.zip`, which needs zlib, and the Boehm GC needs
bdwgc. Install both with [vcpkg](https://vcpkg.io) and set the variables in the
shell that runs `sbt`, here with vcpkg in `C:\vcpkg`:

```powershell
vcpkg install bdwgc zlib --triplet=x64-windows-static
$env:SCALANATIVE_INCLUDE_DIRS = "C:\vcpkg\installed\x64-windows-static\include"
$env:SCALANATIVE_LIB_DIRS = "C:\vcpkg\installed\x64-windows-static\lib"
$env:SCALANATIVE_LINKING_OPTIONS = "-llibzs"
```

The library name depends on the zlib version, see
[zlib on Windows](../user/setup.md#zlib-on-windows).

### Running tests

The commands from the [Quick Start Guide](./quickstart.md#test) work the same on
Windows, for example to run a single test class or a single scripted test:

```powershell
sbt "tests3/testOnly *.RandomTest"
sbt "test-scripted 3 platform-specific/hello-world"
```

### Windows on ARM64

Install the native toolchain and dependencies described in
[Environment setup — Windows on ARM64](../user/setup.md#windows-on-arm64-woa).

The [Windows test workflow](https://github.com/scala-native/scala-native/blob/main/.github/workflows/run-tests-windows.yml)
runs ARM64 GC and runtime tests in debug and release-fast modes using the
[dedicated setup action](https://github.com/scala-native/scala-native/blob/main/.github/actions/windows-arm-setup-env/action.yml).

## Use nix / devenv.sh

The `flake.nix` and `flake.lock` files provide a build environment using nix
flakes. Use `nix develop` to enter a shell with the developer tools available.

This uses [devenv.sh](https://devenv.sh) to implement the shell environment.
See [Using `devenv` with Nix Flakes](https://devenv.sh/guides/using-with-flakes/)
for details on `devenv` usage and limitation with nix flakes.

See `.envrc` in this directory for automatically enabling the shell using
[`direnv`](https://direnv.net/docs/hook.html).


### On Using nix flakes

#### `nixpkgs`

`nixpkgs` is the [most up-to-date distribution with the most
packages](https://nixos.org/blog/announcements/2025/nixos-2505/). In particular `nixpkgs` offers
LLVM and garbage collector library builds for multiple platforms. The relative ease to reliably acquire build
tooling makes `nixpkgs` an attractive option for developers.

There is an additional property of `nixpkgs`: Content addressed dependencies. The flake lock defines the
required content hash of `nixpkgs`. Which implies specific builds of LLVM/clang and other dependencies.
Another developer can reliably reproduce the same environment. This also adds some mitigation against supply
chain attacks.

#### nix flakes

nix flakes is a way to describe dependencies on `nixpkgs` and other repositories. In addition, a nix flake
describes what a repository provides. For example, a compiler repository can describe the exact
dependencies required by the compiler build but also export a build of the compiler as a usable nix package.

For this repository the nix flake uses [devenv.sh](https://devenv.sh) to as a library to build this nix flake.
This provides a [limited `devenv` environment](https://devenv.sh/guides/using-with-flakes/).

nix flakes has contentious points but, arguably, is uniquely capable. For scala-native, there is additional
work required to, for example, enable packages to depend on a nix scala-native compiler build. So this use of
nix flakes here is more aspirational than immediately useful. The primary value is providing a reasonably nice
developer experience for an automatic and correct developer environment.

