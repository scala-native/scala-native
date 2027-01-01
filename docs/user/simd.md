# SIMD vectors

Types in `scala.scalanative.simd` hold a few numbers in one register of the CPU,
and their operations process all of them (the *lanes*) at once:

| Lanes            | 64 bits                           | 128 bits                                       | 256 bits                                         | 512 bits                                          |
|------------------|-----------------------------------|------------------------------------------------|--------------------------------------------------|---------------------------------------------------|
| signed integer   | `Int8x8`, `Int16x4`, `Int32x2`    | `Int8x16`, `Int16x8`, `Int32x4`, `Int64x2`     | `Int8x32`, `Int16x16`, `Int32x8`, `Int64x4`      | `Int8x64`, `Int16x32`, `Int32x16`, `Int64x8`      |
| unsigned integer | `UInt8x8`, `UInt16x4`, `UInt32x2` | `UInt8x16`, `UInt16x8`, `UInt32x4`, `UInt64x2` | `UInt8x32`, `UInt16x16`, `UInt32x8`, `UInt64x4`  | `UInt8x64`, `UInt16x32`, `UInt32x16`, `UInt64x8`  |
| floating point   | `Float32x2`                       | `Float32x4`, `Float64x2`                       | `Float32x8`, `Float64x4`                         | `Float32x16`, `Float64x8`                         |

All of them work on every target. A vector larger than registers of the CPU is
split into as many as needed, see [Wide vectors](#wide-vectors).

In Scala 3 these are names of a generic type, `Simd[N, T]`: `Int32x4` is the same
as `Simd[4, Int]`. In Scala 2 they are separate classes. Code that uses only the
names compiles with both.

``` scala
import scala.scalanative.simd._

def sum(xs: Array[Int]): Int = {
  var acc = Int32x4.zero
  var i = 0
  while (i <= xs.length - 4) {
    acc = acc + Int32x4.load(xs, i)
    i += 4
  }
  var result = acc.sum
  while (i < xs.length) { result += xs(i); i += 1 }
  result
}
```

- `Int32x4(1, 2, 3, 4)`, `Int32x4.splat(1)` and `Int32x4.zero` create a vector,
  `v(1)` reads a lane and `v.updated(1, 7)` replaces it in a copy.
- `load` and `store` take an array and an offset, or a pointer aligned as its
  elements are. `loadAligned` and `storeAligned` need a pointer aligned to the size
  of the vector. Unsigned vectors use arrays of signed numbers, for example
  `UInt8x16.load` takes an `Array[Byte]`: elements of `Array[UByte]` are objects.
- Arithmetic, bitwise operations and shifts work lane by lane. Integers wrap
  around, there is no division of integers. Lanes of unsigned vectors are `UByte`,
  `UShort`, `UInt` or `ULong`, and their comparisons, right shifts and conversions
  are unsigned too.
- `min`, `max` and `abs` work lane by lane too. `sum`, `reduceMin` and `reduceMax`
  join all lanes to a single number. A sum of integers wraps around as numbers of
  the type of a lane do, a sum of floating point numbers can be rounded in a
  different way than when adding them in order. As in `Math.min`, a result is NaN
  if any of the numbers is, and `-0.0` is less than `0.0`.
- `saturatingAdd` and `saturatingSub` of integers return the closest value of a lane
  instead of wrapping around. Floating point vectors have `sqrt` and `fma`:
  `a.fma(b, c)` is `a * b + c` rounded once. Without a CPU instruction for it, as by
  default on x86-64, `fma` is much slower than separate operations.
- `===`, `=!=`, `<`, `<=`, `>` and `>=` compare lanes. The result is a mask, such as
  `Mask32x4`, which tells for each lane whether the comparison holds:
  `(a > b).select(a, Int32x4.zero)` replaces lanes not greater than in `b` by 0. A mask can be used with any
  vector that has as many lanes of the same size. `any` and `all` check its lanes,
  `&`, `|`, `^` and `!` combine masks. `toBitMask` returns an `Int` with a bit for
  each lane, so `Integer.numberOfTrailingZeros` finds the first one that is set.
  Only 64 lanes of `Mask8x64` need a `Long`.
- `a == b` is a `Boolean`: whether all bits of both vectors are the same. Because
  of that `0.0` and `-0.0` are different and a NaN is equal to itself.
  `a.sameLanes(b)` compares values instead, as `(a === b).all` does.
- `a.shuffle(b, 0, 4, 1, 5)` selects lanes of both vectors, 4 is the first lane of
  `b`. The arguments have to be constants. Vectors of bytes have also `swizzle`,
  which takes a vector of indices computed at run time and returns 0 for indices of
  lanes that do not exist. Indices refer to the whole vector, also when it is
  larger than 128 bits. On AArch64 there is one instruction for each 128 bits of
  the result, elsewhere lanes are selected one by one.
- `asInt8x16` and similar methods reinterpret the bits, `asUInt32x4` changes only
  the sign of lanes. `toFloat32x4` and similar ones convert numbers, also to lanes
  twice as wide or narrow: `Int16x4` has `toInt32x4`, and `Int32x4` has
  `toInt16x4`.
- `low` and `high` are halves of a vector, `concat` joins two vectors to one twice
  as large.

Vectors are values: they are boxed only when used as `Any` or as a type argument,
which includes elements of collections and of an `Array[Int32x4]`. Keep numbers
in an `Array[Int]` instead. A field can hold a vector, but not a `@volatile` one.
`isInstanceOf[Int32x4]` and `case v: Int32x4` tell which vector a value of type
`Any` is. Scala 3 warns that it cannot check the type, although it is checked.

## Wide vectors

Registers of 128 bits are in every x86-64 and AArch64 CPU. Larger ones exist on
x86: of 256 bits with AVX, with integer operations since AVX2, and of 512
bits with AVX-512. A program is not compiled for them by default, so a vector of
256 bits takes two registers there. It gives the same results, and can still be
faster than 128 bits, because the CPU executes independent instructions at once.

On RISC-V only CPUs with the extension `v` have vectors. Their registers have at
least 128 bits, and `zvl256b` or `zvl512b` tells that they are larger. A program
is not compiled for any of them by default, and LLVM splits vectors to single
lanes then.

To use the wide registers put a loop in a method with
[target features](cpu-features.md):

``` scala
import scala.scalanative.annotation.TargetFeature.X86
import scala.scalanative.annotation.targetFeatures
import scala.scalanative.meta.CpuFeatures

@targetFeatures(X86.avx2)
def sumWithAvx2(xs: Array[Int]): Int = {
  var acc = Int32x8.zero
  var i = 0
  while (i <= xs.length - 8) {
    acc = acc + Int32x8.load(xs, i)
    i += 8
  }
  var result = acc.sum
  while (i < xs.length) { result += xs(i); i += 1 }
  result
}

def fastSum(xs: Array[Int]): Int =
  if (CpuFeatures.has(X86.avx2)) sumWithAvx2(xs)
  else sum(xs)
```

The alternative is to compile the whole program for newer CPUs, with
`-march=x86-64-v3` in `NativeConfig.compileOptions` for AVX2, or
`-march=x86-64-v4` for AVX-512. On RISC-V it is `-march=rv64gcv` for 128 bits,
`-march=rv64gcv_zvl256b` or `-march=rv64gcv_zvl512b`.
`LinktimeInfo.target.vectorSize` is the size in bytes of the largest vectors that
fit in one register of all these CPUs: 16, 32 or 64. Only the chosen branch is
linked:

``` scala
import scala.scalanative.meta.LinktimeInfo

def fastSum(xs: Array[Int]): Int =
  if (LinktimeInfo.target.vectorSize >= 32) sumOf8Lanes(xs)
  else sumOf4Lanes(xs)
```

It does not depend on the CPU that runs the program, or on features of the method
that uses it. In Scala 3 [`Simd.best`](#the-best-size-for-the-cpu) selects the size
by the CPU too, for code written once.

### Passing vectors

Methods compiled for AVX pass these vectors in different registers than other
ones. Because of that, on x86-64:

- a method with `@targetFeatures` cannot take or return vectors of 256 or 512
  bits, or call methods that do. It is an error when linking. Pass pointers or
  arrays, and mark small methods that it uses with `@alwaysinline`.
- there is no such limit for the vectors that fit in registers of every CPU the
  program is compiled for, of 256 bits with `-march=x86-64-v3`.

AArch64 always passes them in the same way. On RISC-V the limit is for vectors of
all sizes, unless the program is compiled with `-march=rv64gcv` for 128 bits, or
with larger registers for larger vectors.

## Vectors of any size in Scala 3

`Simd[N, T]` is a vector of `N` lanes of type `T`, and `Mask[N, T]` is a result of
comparing such vectors, where `T` is the signed integer as wide as their lanes:

``` scala
val v = Simd[4, Float](1f, 2f, 3f, 4f)
val positive: Mask[4, Int] = v > Simd.zero[4, Float]
val ints: Simd[4, Int] = v.to[Int]
```

`Simd(1f, 2f, 3f, 4f)` is the same vector, its shape follows from the arguments.
Without arguments `Simd[4, Float]` is the shape itself, with the methods that
`Float32x4` has, such as `Simd[4, Float].splat(1f)` or `Simd[4, Float].load(xs, 0)`.

It allows writing code once for vectors of different sizes. The shape has to be
known when compiling, so such methods have to be `inline`:

``` scala
inline def scale[N <: Simd.Lanes, T <: Simd.FloatingLane](
    v: Simd[N, T], by: T): Simd[N, T] = v * Simd.splat[N, T](by)

scale(Float32x4.splat(2f), 3f)
```

`Simd.lanes[N]` is the number of lanes as a value. Only the shapes listed in the
table above exist, others are compile errors. The type of `toBitMask` depends on
`N`, it is `Mask.Bits[N]`: `Long` for 64 lanes and `Int` for fewer of them.

### The best size for the CPU

`Simd.best` runs code with the largest vectors that fit in registers of the CPU:

``` scala
def sum(xs: Array[Int]): Int =
  Simd.best[Int] { s => s.fold(xs)(s.zero)(_ + _).sum }

def dot(xs: Array[Float], ys: Array[Float]): Float =
  Simd.best[Float] { s =>
    s.fold(xs, ys)(s.zero)((acc, x, y) => acc + x * y).sum
  }

def scale(xs: Array[Double], by: Double): Unit =
  Simd.best[Double] { s =>
    val factor = s.splat(by)
    s.mapInPlace(xs)(_ * factor)
  }

def indexOf(xs: Array[Int], x: Int): Int =
  Simd.best[Int] { s =>
    val wanted = s.splat(x)
    s.indexWhere(xs)(_ === wanted)
  }
```

`Int` is the type of lanes. `s` is the shape of vectors, a `Simd.Shape[Int]`, with
methods that create them. `s.N` is the number of lanes as a type, to call `inline`
methods that take it.

These methods of a shape go over whole arrays:

- `fold` joins all elements to a vector, and then `sum`, `reduceMin` or another
  operation joins its lanes. Each lane starts with the initial value, so it has to be
  neutral, as in `fold` of collections: `s.zero` for a sum, `s.splat(Int.MaxValue)` for
  the least value. Elements are joined in a different order than they have in the
  array, which changes how a sum of floating point numbers is rounded.
- `fold` of two arrays takes elements of both at the same index. Arrays of different
  lengths are an `IllegalArgumentException`.
- `mapInPlace` replaces elements with results of the function and returns the same
  array, `map` returns them in a new one, an `IArray` if it was given one.
- `indexWhere` returns the index in the array of the first single element for which a
  comparison holds, or -1. `lastIndexWhere` returns the last one, and searches from the
  end. `exists` and `forall` tell whether it holds for any or for all elements.

The function gets element `i` in lane `i % s.lanes`. When the last elements do not
fill a vector, its other lanes are 0, and what the function returns for them is
ignored. The function has to be a literal, otherwise vectors passed to it are boxed.

Shapes of a fixed size have these methods too, for example `Int32x4.fold`. Unsigned
lanes are read from arrays of signed numbers, so the shape for them is a separate one:

``` scala
def greatest(bytes: Array[Byte]): UByte =
  Simd.best[Byte] { s =>
    val u = Simd[s.N, UByte]
    u.fold(bytes)(u.zero)(_.max(_)).reduceMax
  }
```

Write the loop yourself if it looks at neighbouring elements, changes the type of
elements or works with a `Ptr`. This one counts elements lower than the next one:

``` scala
def countAscents(xs: Array[Int]): Int =
  Simd.best[Int] { s =>
    var acc = s.zero
    var i = 0
    while (i < xs.length - s.lanes) {
      val isLess = s.load(xs, i) < s.load(xs, i + 1)
      acc = acc + isLess.select(s.splat(1), s.zero)
      i += s.lanes
    }
    var result = acc.sum
    while (i < xs.length - 1) {
      if (xs(i) < xs(i + 1)) result += 1
      i += 1
    }
    result
  }
```

`Simd.Kernel` is for code used in many places. It is an object with the type of
lanes, of the argument and of the result:

``` scala
object Sum extends Simd.Kernel[Int, Array[Int], Int] {
  inline def apply[N <: Simd.Lanes](xs: Array[Int]): Int = {
    val s = Simd[N, Int]
    s.fold(xs)(s.zero)(_ + _).sum
  }
}

def sum(xs: Array[Int]): Int = Simd.best(Sum)(xs)
```

On x86 the loop is compiled three times, for 4, 8 and 16 lanes. The wider ones
are methods with target features, and `CpuFeatures.hasAllOf` selects one of them
when the program runs. 256 bits need AVX2 and FMA, 512 bits need the features of
AVX-512 in `x86-64-v4`. On RISC-V there is one more version of 4 lanes, all but one
need `v`, and the wider ones `zvl256b` or `zvl512b`. CPUs without vectors use the
version that is left.

Versions that can't be used, or are always replaced by a wider one with options such
as `-march=x86-64-v3` or `-march=rv64gcv_zvl256b`, are not linked. On other targets
only the version of 128 bits is: NEON has no larger registers, and the ones of SVE
are not used yet.

- The code can use any values from outside of it, except for vectors, and can't take
  or return them. Use arrays, pointers and numbers, or a class that contains them
  for more than one argument of a kernel.
- A lambda can't be used in an `inline` method, where the shape is not known in time.
  Use a kernel there.
- Every use of `Simd.best` contains all versions of the code. Put whole loops in it,
  and use it in a method that other code calls.
- On some CPUs 512 bits are not faster than 256, because they lower the clock speed.

## Instructions of a specific CPU

LLVM exposes instructions as functions named `llvm.*`, which can be declared as
any other extern method. Vectors in their signatures map to the types above, for
example both `Int32x4` and `UInt32x4` to `<4 x i32>`. Some of these functions work everywhere:

``` scala
import scala.scalanative.unsafe._

@extern object Intrinsics {
  @name("llvm.ctpop.v4i32")
  def countBits(v: Int32x4): Int32x4 = extern
}
```

Others exist only on one architecture. The ones that every CPU of the architecture
has, SSE2 on x86-64 and NEON on AArch64, can be called behind a check of the target:

``` scala
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe._

@extern object X86 {
  @name("llvm.x86.sse2.pmadd.wd")
  def multiplyAndAddPairs(a: Int16x8, b: Int16x8): Int32x4 = extern
}

def compute(a: Int16x8, b: Int16x8): Int32x4 =
  if (LinktimeInfo.target.arch == "x86_64") X86.multiplyAndAddPairs(a, b)
  else portable(a, b)
```

`LinktimeInfo` conditions are resolved when linking, so other architectures never
see the intrinsic, which would not compile there.

Instructions that only some CPUs of the architecture have need a method with
`@targetFeatures`, called after a check of the CPU:

``` scala
import scala.scalanative.annotation.TargetFeature.AArch64
import scala.scalanative.annotation.targetFeatures
import scala.scalanative.meta.CpuFeatures

@extern object Arm {
  @name("llvm.aarch64.crypto.sha256su0")
  def sha256su0(a: Int32x4, b: Int32x4): Int32x4 = extern
}

@targetFeatures(AArch64.sha2)
def onArm(a: Int32x4, b: Int32x4): Int32x4 = Arm.sha256su0(a, b)

def schedule(a: Int32x4, b: Int32x4): Int32x4 =
  if (CpuFeatures.has(AArch64.sha2)) onArm(a, b)
  else portable(a, b)
```

See [CPU features](cpu-features.md) for the names of features and the rules for
such methods.

## Limitations

- C functions cannot take or return vectors of 256 or 512 bits, because C passes
  them in memory. It is an error when linking. They can on x86-64, if the program
  is compiled for CPUs with registers of that size. On RISC-V it is an error for
  vectors of all sizes, C passes small ones as integers.
- Constructors of a class cannot differ only by signedness of lanes of vectors, or
  by using a mask in place of a vector.
- Vectors cannot be passed to variadic C functions, or used in signatures of
  `CFuncPtr`.
- C functions that take or return vectors by value are called correctly on 64-bit
  Linux and macOS (x86-64 and AArch64). C compilers for Windows and 32-bit
  targets may pass vectors in a different way, pass a pointer there.
- Vectors work on targets without vector registers, but LLVM splits them to single
  values.
- On targets other than x86-64 and AArch64 a method with `@targetFeatures` cannot
  take or return any vectors, or call methods that do. LLVM intrinsics can be
  called. RISC-V allows vectors that fit in registers of every CPU the program is
  compiled for, see [Passing vectors](#passing-vectors).
