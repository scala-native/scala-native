# SIMD vectors

Types in `scala.scalanative.simd` hold a few numbers in one register of the CPU,
and their operations process all of them (the *lanes*) at once:

| Lanes            | 128 bits                                       | 64 bits                            |
|------------------|------------------------------------------------|------------------------------------|
| signed integer   | `Int8x16`, `Int16x8`, `Int32x4`, `Int64x2`     | `Int8x8`, `Int16x4`, `Int32x2`     |
| unsigned integer | `UInt8x16`, `UInt16x8`, `UInt32x4`, `UInt64x2` | `UInt8x8`, `UInt16x4`, `UInt32x2`  |
| floating point   | `Float32x4`, `Float64x2`                       | `Float32x2`                        |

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
- `a == b` is a `Boolean`: whether all bits of both vectors are the same. Because
  of that `0.0` and `-0.0` are different and a NaN is equal to itself.
  `a.sameLanes(b)` compares values instead, as `(a === b).all` does.
- `a.shuffle(b, 0, 4, 1, 5)` selects lanes of both vectors, 4 is the first lane of
  `b`. The arguments have to be constants. Vectors of bytes have also `swizzle`,
  which takes a vector of indices computed at run time and returns 0 for indices of
  lanes that do not exist. It is one instruction on AArch64, elsewhere lanes are
  selected one by one.
- `asInt8x16` and similar methods reinterpret the bits, `asUInt32x4` changes only
  the sign of lanes. `toFloat32x4` and similar ones convert numbers, also to lanes
  twice as wide or narrow: `Int16x4` has `toInt32x4`, and `Int32x4` has
  `toInt16x4`.
- `low` and `high` are halves of a 128-bit vector, `concat` joins two of 64 bits.

Vectors are values: they are boxed only when used as `Any` or as a type argument,
which includes elements of collections and of an `Array[Int32x4]`. Keep numbers
in an `Array[Int]` instead. A field can hold a vector, but not a `@volatile` one.
`isInstanceOf[Int32x4]` and `case v: Int32x4` tell which vector a value of type
`Any` is. Scala 3 warns that it cannot check the type, although it is checked.

## Vectors of any size in Scala 3

`Simd[N, T]` is a vector of `N` lanes of type `T`, and `Mask[N, T]` is a result of
comparing such vectors, where `T` is the signed integer as wide as their lanes:

``` scala
val v = Simd[4, Float](1f, 2f, 3f, 4f)
val positive: Mask[4, Int] = v > Simd.zero[4, Float]
val ints: Simd[4, Int] = v.to[Int]
```

`Simd(1f, 2f, 3f, 4f)` is the same vector, its shape follows from the arguments.

It allows writing code once for vectors of different sizes. The shape has to be
known when compiling, so such methods have to be `inline`:

``` scala
inline def scale[N <: Simd.Lanes, T <: Simd.FloatingLane](
    v: Simd[N, T], by: T): Simd[N, T] = v * Simd.splat[N, T](by)

scale(Float32x4.splat(2f), 3f)
```

Only the shapes listed in the table above exist, others are compile errors.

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

- There are no vectors of 256 or 512 bits.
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
  take or return vectors, or call methods that do, which is reported when linking.
  Pass a pointer, or mark the called method with `@alwaysinline`. LLVM intrinsics
  can be called. Builds with the optimizer disabled do not inline, so operations on
  vectors are such calls too.
