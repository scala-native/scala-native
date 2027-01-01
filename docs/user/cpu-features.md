# CPU features

A compiler can use only the instructions that every CPU of the target has. For
x86-64 it is a set from 2003, without instructions for SHA-256 or CRC-32 that
almost all CPUs have today. With `@targetFeatures` a single method can use more
of them, and `CpuFeatures.has` tells if the CPU that runs the program has them.

``` scala
import scala.scalanative.annotation.TargetFeature.{AArch64, X86}
import scala.scalanative.annotation.targetFeatures
import scala.scalanative.meta.CpuFeatures
import scala.scalanative.unsafe._

@extern object Intrinsics {
  @name("llvm.aarch64.crc32cw")
  def armCrc32c(crc: Int, data: Int): Int = extern
  @name("llvm.x86.sse42.crc32.32.32")
  def x86Crc32c(crc: Int, data: Int): Int = extern
}

object Crc32c {
  @targetFeatures(AArch64.crc)
  private def onArm(crc: Int, data: Int): Int = Intrinsics.armCrc32c(crc, data)

  @targetFeatures(X86.crc32)
  private def onX86(crc: Int, data: Int): Int = Intrinsics.x86Crc32c(crc, data)

  private def portable(crc: Int, data: Int): Int = ???

  def update(crc: Int, data: Int): Int =
    if (CpuFeatures.has(AArch64.crc)) onArm(crc, data)
    else if (CpuFeatures.has(X86.crc32)) onX86(crc, data)
    else portable(crc, data)
}
```

No C code or build settings are needed, and the same sources compile for every
target.

## Methods that use features

`@targetFeatures` takes one or more names, which have to be constants:

- constants of `scala.scalanative.annotation.TargetFeature`, listed below,
- other features of these architectures, by the name that LLVM uses with `x86.`,
  `aarch64.` or `riscv.` before it: `"x86.amx-tile"`,
- names without a prefix, passed to LLVM on every architecture. Use them for
  architectures other than x86, AArch64 and RISC-V.

Features of other architectures than the target's are skipped. There is no way
to disable a feature.

The program must call the method only when the CPU has the features, otherwise it
may be killed by an illegal instruction. The method:

- is inlined only into methods that have the same features, or anywhere if every
  CPU of the target has them. Put whole loops in it, not single instructions.
  It can't be marked with `@alwaysinline`, nor be an `inline` method of Scala 3.
- does not pass the features to methods and lambdas defined inside it, nor to
  the methods that it calls.
- has to have a body: it can't be abstract or `extern`.
- can take, return and pass [vectors](simd.md) by value only on AArch64, and up
  to 128 bits on x86-64. In other cases the way of passing them depends on the
  features, see [Passing vectors](simd.md#passing-vectors).

## Checking the CPU

`CpuFeatures.has` takes one of the constants listed below. Anything else is a
compile error. `CpuFeatures.hasAllOf` takes more of them, for methods that need all
of these features.

The answer is known when linking if:

- the feature belongs to another architecture, it is `false` then,
- every CPU of the target has the feature, it is `true` then. This depends on
  the target, e.g. every Mac with an Arm CPU has `AArch64.sha2`, and on options
  of the build such as `-march=x86-64-v3`, see `NativeConfig.compileOptions`.
  The CPU of the build machine does not matter, unless you pass
  `-march=native`.

The branch of an `if` that can't be taken is not linked then, so it can call
intrinsics which do not exist on the target. Checks can be joined with `&&`,
`||` and `!`, also with other conditions:

``` scala
if (LinktimeInfo.isLinux && CpuFeatures.has(X86.avx2) && size > 64) ...
```

Both branches are linked if you store the result in a value or return it from a
method, and use it in an `if` later.

In other cases the CPU is asked when the program runs. This happens once, later
checks only read the result, but it is still better to check before a loop than
inside of it. The operating system has to support the feature too: `X86.avx2` is
`false` if it does not preserve the registers of AVX.

The answer is `false` if the system does not tell which features the CPU has.
On x86 it is always known. On AArch64 it is known on Linux, Android, macOS,
Windows, FreeBSD, and OpenBSD since 7.6. On RISC-V it is known on Linux since
6.5. Older versions of these systems do not report the features that they do not
know.

## Features

Constants have the names that LLVM uses, without dots and dashes: `X86.sse42`
is `sse4.2`, and `AArch64.rcpcImmo` is `rcpc-immo`. `X86` covers both 32-bit and
64-bit CPUs, and so does `RiscV`.

| `X86`                    | Constants                                        |
|--------------------------|--------------------------------------------------|
| In every 64-bit CPU      | `cmov`, `cx8`, `fxsr`, `mmx`, `sse`, `sse2`      |
| SSE                      | `sse3`, `ssse3`, `sse41`, `sse42`, `sse4a`       |
| AVX                      | `avx`, `avx2`, `fma`, `fma4`, `xop`, `f16c`, `avxvnni`, `avxvnniint8`, `avxvnniint16`, `avxifma`, `avxneconvert` |
| AVX-512                  | `avx512f`, `avx512cd`, `avx512bw`, `avx512dq`, `avx512vl`, `avx512ifma`, `avx512vbmi`, `avx512vbmi2`, `avx512vnni`, `avx512bitalg`, `avx512vpopcntdq`, `avx512vp2intersect`, `avx512bf16`, `avx512fp16` |
| Cryptography, checksums  | `aes`, `vaes`, `pclmul`, `vpclmulqdq`, `sha`, `sha512`, `sm3`, `sm4`, `gfni`, `crc32` |
| Integers and bits        | `popcnt`, `lzcnt`, `bmi`, `bmi2`, `tbm`, `adx`, `movbe`, `sahf` |
| Atomics, transactions    | `cx16`, `cmpccxadd`, `rtm`, `tsxldtrk`           |
| Random numbers           | `rdrnd`, `rdseed`                                |
| Memory and system        | `cldemote`, `clflushopt`, `clwb`, `clzero`, `movdiri`, `movdir64b`, `prfchw`, `prefetchi`, `mwaitx`, `waitpkg`, `serialize`, `rdpid`, `rdpru`, `xsave`, `xsavec`, `xsaveopt` |

| `AArch64`                | Constants                                        |
|--------------------------|--------------------------------------------------|
| Vectors                  | `dotprod`, `i8mm`, `bf16`, `rdm`, `fullfp16`, `fp16fml`, `complxnum` |
| SVE and SME              | `sve`, `f32mm`, `f64mm`, `sve2`, `sve2Aes`, `sve2Bitperm`, `sve2Sha3`, `sve2Sm4`, `sme`, `smeF64f64`, `smeI16i64`, `sme2` |
| Cryptography, checksums  | `aes` (with PMULL), `sha2` (with SHA-1), `sha3` (with SHA-512), `sm4` (with SM3), `crc` |
| Numbers                  | `fptoint`, `jsconv`, `cssc`, `flagm`, `altnzcv`, `rand` |
| Atomics                  | `lse`, `lse2`, `rcpc`, `rcpcImmo`                |
| Memory                   | `mops`, `ccpp`, `ccdp`                           |
| Security and system      | `pauth`, `bti`, `mte`, `dit`, `sb`, `wfxt` |

| `RiscV`                  | Constants                                        |
|--------------------------|--------------------------------------------------|
| Vectors                  | `v`, `zvl256b`, `zvl512b`, `zvfh`, `zvbb`        |
| Cryptography of vectors  | `zvkb`, `zvbc`, `zvkg`, `zvkned`, `zvknha`, `zvknhb`, `zvksed`, `zvksh` |
| Integers and bits        | `zba`, `zbb`, `zbs`, `zbc`, `zbkb`, `zbkc`, `zbkx`, `zicond` |
| Cryptography             | `zknd`, `zkne`, `zknh`, `zksed`, `zksh`          |
| Floating point numbers   | `zfh`, `zfhmin`, `zfa`                           |

`RiscV.v` has registers of 128 bits or more. `zvl256b` and `zvl512b` tell that they
have at least 256 or 512 bits, but do not enable vectors, so use them with `v`:
`@targetFeatures(RiscV.v, RiscV.zvl256b)`. Checks for `v` are `false` if Linux does
not let the program use vectors.

Features that a program has to turn on first, such as AMX, can be used with
`@targetFeatures` but can't be checked for.
