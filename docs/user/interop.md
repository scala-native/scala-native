# Native code interoperability

Scala Native provides an interop layer that makes it easy to interact
with foreign native code. This includes C and other languages that can
expose APIs via C ABI (e.g. C++, D, Rust etc.)

All of the interop APIs discussed here are defined in
`scala.scalanative.unsafe` package. For brevity, we're going to refer
to that namespace as just `unsafe`.

## Extern objects

Extern objects are simple wrapper objects that demarcate scopes where
methods are treated as their native C ABI-friendly counterparts. They
are roughly analogous to header files with top-level function
declarations in C.

For example, to call C's `malloc` one might declare it as following:

``` scala
import scala.scalanative.unsafe._

@extern
object libc {
  def malloc(size: CSize): Ptr[Byte] = extern
}
```

`extern` on the right hand side of the method definition signifies that
the body of the method is defined elsewhere in a native library that is
available on the library path (see [](#linking-with-native-libraries)). The signature of the
external function must match the signature of the original C function
(see [Finding the right signature](#finding-the-right-signature)).

### Finding the right signature

To find a correct signature for a given C function one must provide an
equivalent Scala type for each of the arguments:

  |C Type                   |Scala Type                                                         |
  |-------------------------|-------------------------------------------------------------------|
  |`void`                   |`Unit`                                                             |
  |`bool`                   |`unsafe.CBool`                                                     |
  |`char`                   |`unsafe.CChar`                                                     |
  |`signed char`            |`unsafe.CSignedChar`                                               |
  |`unsigned char`          |`unsafe.CUnsignedChar`[^1]                                         |
  |`short`                  |`unsafe.CShort`                                                    |
  |`unsigned short`         |`unsafe.CUnsignedShort`[^2]                                        |
  |`int`                    |`unsafe.CInt`                                                      |
  |`long int`               |`unsafe.CLongInt`                                                  |
  |`unsigned int`           |`unsafe.CUnsignedInt`[^3]                                          |
  |`unsigned long int`      |`unsafe.CUnsignedLongInt`[^4]                                      |
  |`long`                   |`unsafe.CLong`                                                     |
  |`unsigned long`          |`unsafe.CUnsignedLong`[^5]                                         |
  |`long long`              |`unsafe.CLongLong`                                                 |
  |`unsigned long long`     |`unsafe.CUnsignedLongLong`[^6]                                     |
  |`size_t`                 |`unsafe.CSize`                                                     |
  |`ssize_t`                |`unsafe.CSSize`                                                    |
  |`ptrdiff_t`              |`unsafe.CPtrDiff`[^7]                                              |
  |`wchar_t`                |`unsafe.CWideChar`                                                 |
  |`char16_t`               |`unsafe.CChar16`                                                   |
  |`char32_t`               |`unsafe.CChar32`                                                   |
  |`float`                  |`unsafe.CFloat`                                                    |
  |`double`                 |`unsafe.CDouble`                                                   |
  |`void*`                  |`unsafe.CVoidPtr`[^8]                                              |
  |`int*`                   |`unsafe.Ptr[unsafe.CInt]`[^9]                                      |
  |`char*`                  |`unsafe.CString`[^10][^11]                                         |
  |`int (*)(int)`           |`unsafe.CFuncPtr1[unsafe.CInt, unsafe.CInt]`[^12][^13]             |
  |`struct { int x, y; }*`  |`unsafe.Ptr[unsafe.CStruct2[unsafe.CInt, unsafe.CInt]]`[^14][^15]  |
  |`struct { int x, y; }`   |Not supported

(linking_with_native_libraries)=
### Linking with native libraries

C compilers typically require to pass an additional `-l mylib` flag to
dynamically link with a library. In Scala Native, one can annotate
libraries to link with using the `@link` annotation.

``` scala
import scala.scalanative.unsafe._

@link("mylib")
@extern
object mylib {
  def f(): Unit = extern
}
```

Whenever any of the members of `mylib` object are reachable, the Scala
Native linker will automatically link with the corresponding native
library.

As in C, library names are specified without the `lib` prefix. For
example, the library [libuv](https://github.com/libuv/libuv) corresponds
to `@link("uv")` in Scala Native.

It is possible to rename functions using the `@name` annotation. Its use
is recommended to enforce the Scala naming conventions in bindings:

``` scala
import scala.scalanative.unsafe._

@link("uv")
@extern
object uv {
  @name("uv_uptime")
  def uptime(result: Ptr[CDouble]): Int = extern
}
```

If a library has multiple components, you could split the bindings into
separate objects as it is permitted to use the same `@link` annotation
more than once.

### Renaming extern methods

Compiled code refers to an extern method by its enclosing object and its
native name. Changing either breaks libraries compiled against the previous
version. To keep them working, leave a method with the old name, in the
same object and with the same signature, and use `externRedirect` as its
body:

``` scala
import scala.scalanative.unsafe._

@link("mylib")
@extern
object mylib {
  @name("mylib_open_v2")
  def open(path: CString, flags: CInt): CInt = extern

  @name("mylib_open")
  private[mylib] def openCompat(path: CString): CInt =
    externRedirect(open(path, 0))
}
```

The body of `externRedirect` can be any expression of the method's result
type. The old name is only visible to Scala Native code, it does not
replace a native function of the same name.

### Inlining of extern methods

With link-time optimization (`nativeConfig ~= { _.withLTO(LTO.thin) }`) the
toolchain may inline a native function into the Scala code that calls it.
Annotate an extern method with `@noinline` or `@alwaysinline` to control this
at its calls:

```scala
import scala.scalanative.unsafe._
import scala.scalanative.annotation.alwaysinline

@extern
object mylib {
  @noinline def lookup_in_thread_cache(key: CInt): CInt = extern
  @alwaysinline def fast_hash(key: CInt): CInt = extern
}
```

A function that reads C thread-local variables should be `@noinline` if it is
called from a continuation or a virtual thread: these can resume on another
thread, while inlined code may keep using the thread-locals of the first one.
The annotation applies to the extern method that is called; an
`externRedirect` method uses the annotation of the extern it calls.

### Variadic functions

Scala Native supports native interoperability with C's variadic
argument list type (i.e. `va_list`), and partially for `...` varargs.
For example `vprintf` and `printf` defined in C as:

``` C
int vprintf(const char * format, va_list arg);
int printf(const char * format, ... );
```

can be declared in Scala as:

``` scala
import scala.scalanative.unsafe._

@extern
object mystdio {
  def vprintf(format: CString, args: CVarArgList): CInt = extern
  def printf(format: CString, args: Any*): CInt = extern
}
```

The limitation of `...` interop requires that its
arguments needs to passed directly to variadic arguments function or
arguments need to be inlined. This is required to obtain enough
information on how arguments show be passed in regards to C ABI. Passing
a sequence to extern method variadic arguments is not allowed and would
result in compilation failure.

For `va_list` interop, one can wrap a function in a nicer API like:

``` scala
import scala.scalanative.unsafe._

def myprintf(format: CString, args: CVarArg*): CInt =
  Zone {
    mystdio.vprintf(format, toCVarArgList(args.toSeq))
  }
```

See [Memory management](#memory-management) for a guide of using
`unsafe.Zone` And then call it just like a regular Scala function:

``` scala
myprintf(c"2 + 3 = %d, 4 + 5 = %d", 2 + 3, 4 + 5)
printf(c"2 + 3 = %d, 4 + 5 = %d", 2 + 3, 4 + 5)
```

### Extern variables

Global variables defined in native code can be bound using `var`
definitions inside an extern object:

``` C
int counter = 0;
const char *greeting = "hello";
const char message[11] = "fourty-two";
int values[4] = {1, 2, 3, 4};
struct point { int x; long long y; } origin = {0, 0};
```

``` scala
import scala.scalanative.unsafe._

@extern
object globals {
  var counter: CInt = extern
  var greeting: CString = extern
  var message: CArray[CChar, Nat.Digit2[Nat._1, Nat._1]] = extern
  var values: CArray[CInt, Nat._4] = extern
  var origin: CStruct2[CInt, CLongLong] = extern
}
```

Reading a variable of a primitive, pointer or function pointer type
loads its current value, and assigning to it stores a new value.

Variables of `CArray` and `CStructN` types are bound to the native
object itself: reading them gives a `CArray` or `CStructN` that points
to the global's memory, without copying it. Modify such globals through
their elements or fields, e.g. `globals.values(0) = 42` or
`globals.origin._1 = 1`. Assigning a new value to the variable itself
is a compilation error.

The `CArray` length should match the size of the native array.

Arrays declared without a size, such as `extern const char version[];`,
can be bound as a pointer to their first element by annotating the
variable with `@byAddress`:

``` scala
import scala.scalanative.unsafe._

@extern
object lib {
  @byAddress var version: CString = extern
}
```

Reading an `@byAddress` variable gives the address of the native symbol
instead of the value stored in it, like the array-to-pointer conversion
in C. The annotation can only be used on extern variables of a pointer
type, such as `Ptr[T]` or `CString`, and such variables cannot be
assigned.

(exported_methods)=
## Exported methods

For initialization, calls from foreign runtime threads, and host integration,
see [Embedding Scala Native](embedding.md). To inspect Scala exceptions caught
by C++ code, see
[Inspecting Scala exceptions in C++ hosts](embedding.md#inspecting-scala-exceptions-in-c-hosts).

When linking Scala Native as library, you can mark functions that should
visible in created library with `@exported(name: String)` annotation. In
case if you omit or use null as the argument for name extern function
name match the name of the method. Currently, only static object methods
can be exported. To export accessors of field or variable in static
object use `@exportAccessors(getterName: String, setterName: String)`.
If you omit the explicit names in the annotation constructor, Scala
Native would create exported methods with `set_` and `get_` prefixes and
name of field.

`int ScalaNativeInit(void);` function is special exported
function that needs to be called before invoking any code defined in
Scala Native. It returns `0` on successful initialization
and a non-zero value otherwise.

For dynamic libraries a constructor
would be generated to invoke `ScalaNativeInit` function
automatically upon loading library or startup of the program.

If for some reason you need to disable automatic initialization of Scala Native
upon loading dynamic library and invoke it manually in user code set
`SCALANATIVE_NO_DYLIB_CTOR` environment variable. You can
also disable generation of library constructors by defining
`-DSCALANATIVE_NO_DYLIB_CTOR` in
NativeConfig::compileOptions of your build.

``` scala
import scala.scalanative.unsafe._

object myLib{
  @exportAccessors("mylib_current_count", "mylib_set_counter")
  var counter: Int = 0

  @exportAccessors("error_message")
  val ErrorMessage: CString = c"Something bad just happend!"

  @exported
  def addLongs(l: Long, r: Long): Long = l + r

  @exported("mylib_addInts")
  def addInts(l: Int, r: Int): Int = l + r
}
```

``` c
// libmylib.h
int ScalaNativeInit(void);
long addLongs(long, long);
int mylib_addInts(int, int);
int mylib_current_count();
void mylib_set_counter(int);

// test.c
#include "libmylib.h"
#include <assert.h>
#include <stdio.h>

int main(int argc, char** argv){
  // This function needs to be called before invoking any methods defined in Scala Native.
  // Might be called automatically unless SCALANATIVE_NO_DYLIB_CTOR env variable is set.
  assert(ScalaNativeInit() == 0);
  addLongs(0L, 4L);
  mylib_addInts(4, 0);
  printf("Current count %d\n", mylib_current_count());
  mylib_set_counter(42);
  // ...
}
```

## Pointer types

Scala Native provides a built-in equivalent of C's pointers via
`unsafe.Ptr[T]` data type. Under the hood pointers are implemented using
unmanaged machine pointers.

Operations on pointers are closely related to their C counterparts and
are compiled into equivalent machine code:

  |Operation         |C syntax              |Scala Syntax      |
  |------------------|----------------------|------------------|
  |Load value        |`*ptr`                |`!ptr`            |
  |Store value       |`*ptr = value`        |`!ptr = value`    |
  |Pointer to index  |`ptr + i`, `&ptr[i]`  |`ptr + i`         |
  |Elements between  |`ptr1 - ptr2`         |`ptr1 - ptr2`     |
  |Load at index     |`ptr[i]`              |`ptr(i)`          |
  |Store at index    |`ptr[i] = value`      |`ptr(i) = value`  |
  |Pointer to field  |`&ptr->name`          |`ptr.atN`         |
  |Load a field      |`ptr->name`           |`ptr._N`          |
  |Store a field     |`ptr->name = value`   |`ptr._N = value`  |

Where `N` is the index of the field `name` in the struct. See [Memory
layout types](#memory-layout-types) for details.

### Function pointers

It is possible to use external functions that take function pointers.
For example given the following signature in C:

``` C
void test(void (* f)(char *));
```

One can declare it as follows in Scala Native:

``` scala
def test(f: unsafe.CFuncPtr1[CString, Unit]): Unit = unsafe.extern
```

`CFuncPtrN` types are final classes containing pointer to
underlying C function pointer. They automatically handle boxing call
arguments and unboxing result. You can create them from C pointer using
`CFuncPtr` helper methods:

``` scala
def fnDef(str: CString): CInt = ???

val anyPtr: CVoidPtr = CFuncPtr.toPtr {
  CFuncPtr1.fromScalaFunction(fnDef)
}

type StringLengthFn = CFuncPtr1[CString, CInt]
val func: StringLengthFn = CFuncPtr.fromPtr[StringLengthFn](anyPtr)
func(c"hello")
```

It's also possible to create `CFuncPtrN` from Scala
`FunctionN`. You can do this by using implicit method
conversion method from the corresponding companion object.

``` scala
import scalanative.unsafe.CFuncPtr0
def myFunc(): Unit = println("hi there!")

val myFuncPtr: CFuncPtr0[Unit] = CFuncPtr0.fromScalaFunction(myFunc)
val myImplFn: CFuncPtr0[Unit] = myFunc _
val myLambdaFuncPtr: CFuncPtr0[Unit] = () => println("hello!")
```

On Scala 2.12 or newer, the Scala language automatically converts from
closures to SAM types:

``` scala
val myfuncptr: unsafe.CFuncPtr0[Unit] = () => println("hi there!")
```

### Callbacks on native threads

A native library can call a function pointer on a thread it created itself.
This is how Apple's libdispatch (Grand Central Dispatch) runs every callback,
including those of FSEvents and Network.framework, and how thread pools of
other libraries behave. Such a thread is attached to the runtime when it
enters Scala: it gets a `Thread` identity, can allocate, and takes part in
garbage collection. It is detached when the library terminates it. See
[Calls from foreign threads](embedding.md#calls-from-foreign-threads).

``` scala
@extern object dispatch {
  type Work = CFuncPtr1[CVoidPtr, Unit]
  def dispatch_get_global_queue(identifier: CSSize, flags: CSize): CVoidPtr = extern
  def dispatch_group_create(): CVoidPtr = extern
  def dispatch_group_async_f(group: CVoidPtr, queue: CVoidPtr, context: CVoidPtr, work: Work): Unit = extern
  @blocking def dispatch_group_wait(group: CVoidPtr, timeout: CUnsignedLongLong): CSSize = extern
}
```

Programs using such libraries need to follow these rules:

-   Enable multithreading explicitly with
    `nativeConfig ~= { _.withMultithreading(true) }`. Threads created by
    native libraries are not detected when linking, so a program which
    does not start any `Thread` on its own would be built single-threaded.
    The main thread of a single-threaded executable never yields the runtime,
    a call from any other thread terminates the program with an error.
-   Annotate with [`@blocking`](lang.md#multithreading) every extern method
    which waits for the callbacks, like `dispatch_group_wait`,
    `dispatch_sync_f` or `dispatch_semaphore_wait`. Otherwise a garbage
    collection started by a callback waits for the calling thread, and
    terminates the program when it does not return before the collector's
    synchronization timeout.
-   Do not let exceptions escape the callback. The native caller of such
    a thread cannot handle them, the program terminates.
-   The context pointer passed along with the callback is not traced by the
    garbage collector. An object referred only from there can be collected
    before the callback runs, keep it reachable from Scala until then.
-   Keep the main thread alive, for example waiting in
    `dispatch_semaphore_wait` or in a run loop. Leaving it through
    `pthread_exit` while other threads keep running Scala, as
    `dispatch_main` does, is not supported.

The same rules apply to blocks, required by APIs like Network.framework. A
block is a struct defined by the [Clang block ABI](https://clang.llvm.org/docs/Block-ABI-Apple.html)
whose `invoke` field is a function pointer taking the block as its first
argument. It can be laid out using `CStruct` and copied to the heap with
`_Block_copy`. The copy and dispose helpers of its descriptor tell when the
Scala closure it refers to is no longer needed. See the
[libdispatch tests](https://github.com/scala-native/scala-native/tree/main/scripted-tests/platform-specific/apple-libdispatch)
for a working example.

### Memory management

Unlike standard Scala objects that are managed automatically by the
underlying runtime system, one has to be extra careful when working with
unmanaged memory.

1.  **Zone allocation.** (since 0.3)

    > Zones (also known as memory regions/contexts) are a technique for
    > semi-automatic memory management. Using them one can bind
    > allocations to a temporary scope in the program and the zone
    > allocator will automatically clean them up for you as soon as
    > execution goes out of it:
    >
    > ``` scala
    > import scala.scalanative.unsafe._
    >
    > // For Scala 3
    > Zone {
    >   val buffer = alloc[Byte](n)
    > }
    > // For Scala 2, works, but is not idiomatic on Scala 3
    > Zone.acquire { implicit z =>
    >   val buffer = alloc[Byte](n)
    > }
    > ```

    `alloc` requests memory sufficient to contain `n` values
    of a given type. If number of elements is not specified, it defaults
    to a single element. Memory is zeroed out by default.

    Zone allocation is the preferred way to allocate temporary unmanaged
    memory. It's idiomatic to use implicit zone parameters to abstract
    over code that has to zone allocate.

    One typical example of this are C strings that are created from
    Scala strings using `unsafe.toCString`. The conversion takes
    implicit zone parameter and allocates the result in that zone.

    When using zone allocated memory one has to be careful not to
    capture this memory beyond the lifetime of the zone. Dereferencing
    zone-allocated memory after the end of the zone is undefined
    behavior.

    Memory of an open zone is scanned conservatively by the garbage
    collector, so objects referenced from it stay alive until the zone
    is closed.

2.  **Stack allocation.**

    > Scala Native provides a built-in way to perform stack allocations
    > of using `unsafe.stackalloc` function:
    >
    > ``` scala
    > val buffer = unsafe.stackalloc[Byte](256)
    > ```
    >
    > This code will allocate 256 bytes that are going to be available
    > until the enclosing method returns. Number of elements to be
    > allocated is optional and defaults to 1 otherwise. Memory **is
    > zeroed out** by default.
    >
    > When using stack allocated memory one has to be careful not to
    > capture this memory beyond the lifetime of the method.
    > Dereferencing stack allocated memory after the method's execution
    > has completed is undefined behavior.

3.  **Manual heap allocation.**

    > Scala Native's library contains a bindings for a subset of the
    > standard libc functionality. This includes the trio of `malloc`,
    > `realloc` and `free` functions that are defined in `libc.stdlib`
    > extern object.
    >
    > Calling those will let you allocate memory using system's
    > standard dynamic memory allocator. Every single manual allocation
    > must also be freed manually as soon as it's not needed any
    > longer. This memory is not scanned by the garbage collector.
    >
    > Apart from the standard system allocator one might also bind to
    > plethora of 3-rd party allocators such as
    > [jemalloc](http://jemalloc.net/) to serve the same purpose.

### Atomic operations

`scala.scalanative.concurrent.atomic` adds atomic operations to variables:
the `var`s of classes and objects, elements of arrays and values behind
pointers.

``` scala
import scala.scalanative.concurrent.atomic._
import scala.scalanative.unsafe._

class Counter { @volatile var value: Int = 0 }

def example(counter: Counter, array: Array[Long], ptr: Ptr[CInt]) = {
  counter.value.atomic.fetchAdd(1)
  array(0).atomic.store(42L, MemoryOrder.Release)
  (!ptr).atomic.compareAndSet(0, 1)
}
```

Every type has `load`, `store`, `exchange`, `compareAndSet`,
`weakCompareAndSet` and `compareAndExchange`, which returns the value found.
Integers have also `fetchAdd`, `fetchSub`, `fetchAnd`, `fetchOr` and
`fetchXor`, booleans the last three. The operations are sequentially
consistent, unless given a `MemoryOrder`. `Fence.thread` and `Fence.signal`
are the fences.

The location can be kept in a local `val`, which checks an array index only
once, passed to a method or returned. It does not compile to capture it in a
closure, to store it in a field or to box it, e.g. in a collection: use the
variable or a pointer there.

``` scala
def update(array: Array[Int], index: Int)(f: Int => Int): Unit = {
  val element = array(index).atomic
  var value = element.load()
  while (!element.weakCompareAndSet(value, f(value))) value = element.load()
}
```

`.atomic` does not compile for local variables and
`var`s of traits, and in fields and arrays for the types that are boxed there,
e.g. `Ptr` and `UInt`. These work behind pointers.

An atomic operation needs an address aligned to the size of the value. Fields of
classes, elements of arrays and memory of `stackalloc` always are. Mind 64-bit
values in C structs and in memory allocated by hand on 32-bit platforms: x86
Linux aligns such a member of a struct to 4 bytes only.

In Scala 2 the operations that take a value do not compile for a variable of a
type with a wildcard, such as `Foo[_]`: declare it as e.g. `Foo[AnyRef]`.

### Undefined behavior

Similarly to their C counter-parts, behavior of operations that access
memory is subject to undefined behaviour for following conditions:

1.  Dereferencing null.
2.  Out-of-bounds memory access.
3.  Use-after-free.
4.  Use-after-return.
5.  Double-free, invalid free.

### Memory layout types

Memory layout types are auxiliary types that let one specify memory
layout of unmanaged memory. They are meant to be used purely in
combination with native pointers and do not have a corresponding
first-class values backing them.

-   `unsafe.Ptr[unsafe.CStructN[T1, ..., TN]]`

    Pointer to a C struct with up to 22 fields. Type parameters are the
    types of corresponding fields. One may access fields of the struct
    using `_N` helper methods on a pointer value:

    ``` scala
    val ptr = unsafe.stackalloc[unsafe.CStruct2[Int, Int]]()
    ptr._1 = 10
    ptr._2 = 20
    println(s"first ${ptr._1}, second ${ptr._2}")
    ```

    Here `_N` is an accessor for the field number N.

-   `unsafe.Ptr[unsafe.CArray[T, N]]`

    Pointer to a C array with statically-known length `N`. Length is
    encoded as a type-level natural number. Natural numbers are types
    that are composed of base naturals `Nat._0, ... Nat._9` and an
    additional `Nat.DigitN` constructors, where `N` refers to number of
    digits in the given number. So for example number `1024` is going to
    be encoded as following:

        import scalanative.unsafe._, Nat._

        type _1024 = Digit4[_1, _0, _2, _4]

    Once you have a natural for the length, it can be used as an array
    length:

        val arrptr = unsafe.stackalloc[CArray[Byte, _1024]]()

    You can find an address of n-th array element via `arrptr.at(n)`.

### Byte strings

Scala Native supports byte strings via `c"..."` string interpolator that
gets compiled down to pointers to statically-allocated zero-terminated
strings (similarly to C):

``` scala
import scalanative.unsafe._
import scalanative.libc._

// CString is an alias for Ptr[CChar]
val msg: CString = c"Hello, world!"
stdio.printf(msg)
```

It does not allow any octal values or escape characters not supported by
Scala compiler, like `\a` or `\?`, but also Unicode escapes. It is
possible to use C-style hex values up to value 0xFF, e.g.
`c"Hello \x61\x62\x63"`

Additionally, we also expose two helper functions `unsafe.fromCString`
and `unsafe.toCString` to convert between C-style `CString`
(sequence of Bytes, usually interpreted as UTF-8 or ASCII) and
Java-style `String` (sequence of 2-byte Chars usually
interpreted as UTF-16).

It's worth to remember that `unsafe.toCString` and `c"..."` interpreter cannot be used interchangeably as they handle literals differently.
Helper methods `unsafe.fromCString` and `unsafe.toCString` are charset aware.
They will always assume `String` is UTF-16, and take a `Charset` parameter to know what encoding to assume for the byte string (`CString`) - if not present it is UTF-8.

If passed a null as an argument, they will return a null of the appropriate
type instead of throwing a NullPointerException.


### Platform-specific types

Scala Native defines the type `Size` and its unsigned counterpart, `USize`.
A size corresponds to `Int` on 32-bit architectures and to `Long` on 64-bit
ones.

### Size and alignment of types

In order to statically determine the size of a type, you can use the `sizeof`
function which is Scala Native's counterpart of the eponymous C operator. It
returns the size in bytes:

``` scala
println(unsafe.sizeof[Byte])    // 1
println(unsafe.sizeof[CBool])   // 1
println(unsafe.sizeof[CShort])  // 2
println(unsafe.sizeof[CInt])    // 4
println(unsafe.sizeof[CLong])   // 8
```

It can also be used to obtain the size of a structure:

``` scala
type TwoBytes = unsafe.CStruct2[Byte, Byte]
println(unsafe.sizeof[TwoBytes])  // 2
```

Additionally, you can also use `alignmentof` to find the alignment of a given type:

``` scala
println(unsafe.alignmentof[Int])                         // 4
println(unsafe.alignmentof[unsafe.CStruct2[Byte, Long]]) // 8
```

### Unsigned integer types

Scala Native provides support for four unsigned integer types:

1. `unsigned.UByte`
2. `unsigned.UShort`
3. `unsigned.UInt`
4. `unsigned.ULong`
5. `unsigned.USize`

They share the same primitive operations as signed integer types.
Primitive operation between two integer values are supported only
if they have the same signedness (they must both signed or both unsigned.)

Conversions between signed and unsigned integers must be done explicitly
using `byteValue.toUByte`, `shortValue.toUShort`, `intValue.toUInt`, `longValue.toULong`, `sizeValue.toUSize`
and conversely `unsignedByteValue.toByte`, `unsignedShortValue.toShort`, `unsignedIntValue.toInt`,
`unsignedLongValue.toLong`, `unsignedSizeValue.toSize`.

Universal equality is supported between signed and unsigned integers, for example `-1.toUByte == 255` or `65535 == -1.toUShort` would yield `true`,
However, similar to signed integers on JVM, class equality between different (boxed) integer types is not supported.
Usage of `-1.toUByte.equals(255)` would return `false`, as we're comparing different boxed types (`scala.scalanative.unsigned.UByte` with `java.lang.Integer`)

Continue to [native](./native.md).

[^1]: See [Unsigned integer types](#unsigned-integer-types).

[^2]: See [Unsigned integer types](#unsigned-integer-types).

[^3]: See [Unsigned integer types](#unsigned-integer-types).

[^4]: See [Unsigned integer types](#unsigned-integer-types).

[^5]: See [Unsigned integer types](#unsigned-integer-types).

[^6]: See [Unsigned integer types](#unsigned-integer-types).

[^7]: See [Pointer types](#pointer-types).

[^8]: See [Pointer types](#pointer-types).

[^9]: See [Pointer types](#pointer-types).

[^10]: See [Pointer types](#pointer-types).

[^11]: See [Byte strings](#byte-strings).

[^12]: See [Pointer types](#pointer-types).

[^13]: See [Function pointers](#function-pointers).

[^14]: See [Pointer types](#pointer-types).

[^15]: See [Memory layout types](#memory-layout-types).
