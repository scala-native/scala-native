# Native Intermediate Representation

NIR is high-level object-oriented SSA-based representation. The core of
the representation is a subset of LLVM instructions, types and values,
augmented with a number of high-level primitives that are necessary to
efficiently compile modern languages like Scala.

## Introduction

Let's have a look at the textual form of NIR generated for a simple Scala
module:

``` scala
object Test {
  def main(args: Array[String]): Unit =
    println("Hello, world!")
}
```

Would map to:

``` text
pin(@Test$::init) module @Test$ : @java.lang.Object

def @Test$::main_class.ssnr.ObjectArray_unit : (module @Test$, class @scala.scalanative.runtime.ObjectArray) => unit {
  %src.2(%src.0 : module @Test$, %src.1 : class @scala.scalanative.runtime.ObjectArray):
    %src.3 = module @scala.Predef$
    %src.4 = method %src.3 : module @scala.Predef$, @scala.Predef$::println_class.java.lang.Object_unit
    %src.5 = call[(module @scala.Predef$, class @java.lang.Object) => unit] %src.4 : ptr(%src.3 : module @scala.Predef$, "Hello, world!")
    ret %src.5 : unit
}

def @Test$::init : (module @Test$) => unit {
  %src.1(%src.0 : module @Test$):
    %src.2 = call[(class @java.lang.Object) => unit] @java.lang.Object::init : ptr(%src.0 : module @Test$)
    ret unit
}
```

Here we can see a few distinctive features of the representation:

1.  At its core NIR is very much a classical SSA-based representation.
    The code consists of basic blocks of instructions. Instructions take
    value and type parameters. Control flow instructions can only appear
    as the last instruction of the basic block.
2.  Basic blocks have parameters. Parameters directly correspond to phi
    instructions in the classical SSA.
3.  The representation is strongly typed. All parameters have explicit
    type annotations. Instructions may be overloaded for different types
    via type parameters.
4.  Unlike LLVM, it has support for high-level object-oriented features
    such as garbage-collected classes, traits and modules. They may
    contain methods and fields. There is no overloading or access
    control modifiers so names must be mangled appropriately.
5.  All definitions live in a single top-level scope indexed by globally
    unique names. During compilation they are lazily loaded until all
    reachable definitions have been discovered.

### NIR files

The compiler plugin stores the definitions of a class in a `.nir` file next to,
and named like, its `.class` file, so that the linker and build tools can find it
by the name of the class. Closures that cannot use [lambda](#lambda) get an
anonymous class `Enclosing$$Lambda$N`. It has no JVM class, so it is stored in
the file of `Enclosing`. The only files without a class of the same name are
companions that Scala 3 emits just as NIR, and a few
[renamed](https://github.com/scala-native/scala-native/blob/main/nscplugin/src/main/scala-3/scala/scalanative/nscplugin/NirGenName.scala)
classes of the Java standard library.

Scala Native 0.5.14 and older stored anonymous classes in separate files. The
linker still reads them, unless the file of the enclosing class has the class.

## Definitions

### Var

``` text
..$attrs var @$name: $ty = $value
```

Corresponds to LLVM's [global
variables](http://llvm.org/docs/LangRef.html#global-variables) when used
in the top-level scope and to fields, when used as a member of classes
and modules.

### Const

``` text
..$attrs const @$name: $type = $value
```

Corresponds to LLVM's [global
constant](http://llvm.org/docs/LangRef.html#global-variables). Constants
may only reside on the top-level and can not be members of classes and
modules.

### Declare

``` text
..$attrs def @$name: $type
```

Correspond to LLVM's
[declare](http://llvm.org/docs/LangRef.html#functions) when used on the
top-level of the compilation unit and to abstract methods when used
inside classes and traits.

### Define

``` text
..$attrs def @$name: $type { ..$blocks }
```

Corresponds to LLVM's
[define](http://llvm.org/docs/LangRef.html#functions) when used on the
top-level of the compilation unit and to normal methods when used inside
classes, traits and modules.

### Struct

``` text
..$attrs struct @$name { ..$types }
```

Corresponds to LLVM's [named
struct](http://llvm.org/docs/LangRef.html#structure-types).

### Trait

``` text
..$attrs trait @$name : ..$traits
```

Scala-like traits. May contain abstract and concrete methods as members.

### Class

``` text
..$attrs class @$name : $parent, ..$traits
```

Scala-like classes. May contain vars, abstract and concrete methods as
members.

### Module

``` text
..$attrs module @$name : $parent, ..$traits
```

Scala-like modules (i.e. `object $name`) May only contain vars and
concrete methods as members.

## Types

### Void

``` text
void
```

Corresponds to LLVM's
[void](http://llvm.org/docs/LangRef.html#void-type).

### Vararg

``` text
...
```

Corresponds to LLVM's
[varargs](http://www.llvm.org/docs/LangRef.html#function-type). May only
be nested inside function types.

### Pointer

``` text
ptr
```

Corresponds to LLVM's [pointer
type](http://llvm.org/docs/LangRef.html#pointer-type) with a major
distinction of not preserving the type of memory that's being pointed
at. Pointers are going to become untyped in LLVM in near future too.

### Boolean

``` text
bool
```

Corresponds to LLVM's
[i1](http://llvm.org/docs/LangRef.html#integer-type).

### Integer

``` text
i8
i16
i32
i64
```

Corresponds to LLVM [integer
types](http://llvm.org/docs/LangRef.html#integer-type). Unlike LLVM we
do not support arbitrary width integer types at the moment.

### Float

``` text
f32
f64
```

Corresponds to LLVM's [floating point
types](http://llvm.org/docs/LangRef.html#floating-point-types).

### Array

``` text
[$type x N]
```

Corresponds to LLVM's [aggregate array
type](http://llvm.org/docs/LangRef.html#array-type).

### Vector

``` text
<N x $type>
```

A fixed number of values (lanes) of an integer, floating point or boolean type,
which the CPU keeps in one register and processes at once. Corresponds to LLVM's
[vector type](http://llvm.org/docs/LangRef.html#vector-type). Vectors hold no
references, so the garbage collector never looks at them.

Methods with vectors in their signature cannot be called by reflective calls.

### Function

``` text
(..$args) => $ret
```

Corresponds to LLVM's [function
type](http://llvm.org/docs/LangRef.html#function-type).

### Struct

``` text
struct @$name
struct { ..$types }
```

Has two forms: named and anonymous. Corresponds to LLVM's [aggregate
structure type](http://www.llvm.org/docs/LangRef.html#t-struct).

### Unit

``` text
unit
```

A reference type that corresponds to `scala.Unit`.

### Nothing

``` text
nothing
```

Corresponds to `scala.Nothing`. May only be used a function return type.

### Class

``` text
class @$name
```

A reference to a class instance.

### Trait

``` text
trait @$name
```

A reference to a trait instance.

### Module

``` text
module @$name
```

A reference to a module.

## Control-Flow

### unreachable

``` text
unreachable
```

If execution reaches undefined instruction the behaviour of execution is
undefined starting from that point. Corresponds to LLVM's
[unreachable](http://llvm.org/docs/LangRef.html#unreachable-instruction).

### ret

``` text
ret $value
```

Returns a value. Corresponds to LLVM's
[ret](http://llvm.org/docs/LangRef.html#ret-instruction).

### jump

``` text
jump $next(..$values)
```

Jumps to the next basic block with provided values for the parameters.
Corresponds to LLVM's unconditional version of
[br](http://llvm.org/docs/LangRef.html#br-instruction).

### if

``` text
if $cond then $next1(..$values1) else $next2(..$values2)
```

Conditionally jumps to one of the basic blocks. Corresponds to LLVM's
conditional form of
[br](http://llvm.org/docs/LangRef.html#br-instruction).

### switch

``` text
switch $value {
   case $value1 => $next1(..$values1)
   ...
   default      => $nextN(..$valuesN)
}
```

Jumps to one of the basic blocks if `$value` is equal to corresponding
`$valueN`. Corresponds to LLVM's
[switch](http://llvm.org/docs/LangRef.html#switch-instruction).

### invoke

``` text
invoke[$type] $ptr(..$values) to $success unwind $failure
```

Invoke function pointer, jump to success in case value is returned,
unwind to failure if exception was thrown. Corresponds to LLVM's
[invoke](http://llvm.org/docs/LangRef.html#invoke-instruction).

### throw

``` text
throw $value
```

Throws the values and starts unwinding.

### try

``` text
try $succ catch $failure
```

## Operands

All non-control-flow instructions follow a general pattern of
`%$name = $opname[..$types] ..$values`. Purely side-effecting operands
like `store` produce `unit` value.

### call

``` text
call[$type] $ptr(..$values)
```

Calls given function of given function type and argument values.
Corresponds to LLVM's
[call](http://llvm.org/docs/LangRef.html#call-instruction).

### load

``` text
[atomic] load[$type] $ptr [$order] [$access] [align $n]
```

Load value of given type from memory. Corresponds to LLVM's
[load](http://llvm.org/docs/LangRef.html#load-instruction). The optional
operands are described at `store`.

### store

``` text
[atomic] store[$type] $ptr, $value [$order] [$access] [align $n]
```

Store value of given type to memory. Corresponds to LLVM's
[store](http://llvm.org/docs/LangRef.html#store-instruction).

`align $n` says that the address is aligned to `n` bytes. Without it the address
has to be aligned as the type is, but at most to the size of a pointer. For
example, 8 bytes are enough for a vector of 128 bits on 64-bit targets.

`$order` is the memory order of an atomic access. `$access` says what the
access reads or writes: `field` (a field of an object), `arrayelem` (an element
of an array), `arraylength` (the length of an array, written only when the
array is allocated). Without it the access is `raw`: any memory, through any
type. Only the lowering of field and array operations emits the other kinds,
and only `raw` accesses may read or write a location through a type other than
its declared one. The access kind is not stored in NIR files.

### elem

``` text
elem[$type] $ptr, ..$indexes
```

Compute derived pointer starting from given pointer. Corresponds to
LLVM's
[getelementptr](http://llvm.org/docs/LangRef.html#getelementptr-instruction).

### extract

``` text
extract[$type] $aggrvalue, $index
```

Extract element from aggregate value. Corresponds to LLVM's
[extractvalue](http://llvm.org/docs/LangRef.html#extractvalue-instruction).

### insert

``` text
insert[$type] $aggrvalue, $value, $index
```

Create a new aggregate value based on existing one with element at index
replaced with new value. Corresponds to LLVM's
[insertvalue](http://llvm.org/docs/LangRef.html#insertvalue-instruction).

### stackalloc

``` text
stackalloc[$type]()
```

Stack allocate a slot of memory big enough to store given type.
Corresponds to LLVM's
[alloca](http://llvm.org/docs/LangRef.html#alloca-instruction).

### bin

``` text
$bin[$type] $value1, $value2`
```

Where `$bin` is one of the following: `iadd`, `fadd`, `isub`, `fsub`,
`imul`, `fmul`, `sdiv`, `udiv`, `fdiv`, `srem`, `urem`, `frem`, `shl`,
`lshr`, `ashr` , `and`, `or`, `xor`. Depending on the type and
signedness, maps to either integer or floating point [binary
operations](http://llvm.org/docs/LangRef.html#binary-operations) in
LLVM.

### comp

``` text
$comp[$type] $value1, $value2
```

Where `$comp` is one of the following: `eq`, `neq`, `lt`, `lte`, `gt`,
`gte`. Depending on the type, maps to either
[icmp](http://llvm.org/docs/LangRef.html#icmp-instruction) or
[fcmp](http://llvm.org/docs/LangRef.html#fcmp-instruction) with
corresponding comparison flags in LLVM.

### conv

``` text
$conv[$type] $value
```

Where `$conv` is one of the following: `trunc`, `zext`, `sext`,
`fptrunc`, `fpext`, `fptoui`, `fptosi`, `uitofp`, `sitofp`, `ptrtoint`,
`inttoptr`, `bitcast`. Corresponds to LLVM [conversion
instructions](http://llvm.org/docs/LangRef.html#conversion-operations)
with the same name.

### atomics

``` text
atomicload[$type] $ptr order $order
atomicstore[$type] $ptr, $value order $order
atomicupdate $update[$type] $ptr, $value order $order
cmpxchg[$type] $ptr, $expected, $desired order $success, $failure
cmpxchg weak[$type] $ptr, $expected, $desired order $success, $failure
atomicfence order $order
signalfence order $order
```

Atomic operations, where `$update` is one of `exchange`, `add`, `sub`,
`and`, `or`, `xor`. An `$order` is an `int` of
`scala.scalanative.concurrent.atomic.MemoryOrder`, a constant one maps to the LLVM
ordering, any other is switched on. `atomicupdate` yields the previous value,
`cmpxchg` the previous value and whether it stored. Correspond to LLVM's
[atomicrmw](http://llvm.org/docs/LangRef.html#atomicrmw-instruction),
[cmpxchg](http://llvm.org/docs/LangRef.html#cmpxchg-instruction) and
[fence](http://llvm.org/docs/LangRef.html#fence-instruction).

### Operations on vectors

`bin`, `comp` and `conv` accept vectors and work on each lane separately, only
division and remainder of integers are not defined on them. The
result of `comp` is a vector of booleans, the number of lanes stays the same in
all conversions but `bitcast`, which only requires vectors of the same size.
`fptosi` and `fptoui` of vectors convert values out of range to the closest
integer, NaN to 0.

``` text
vectorextract $vector, $index
vectorinsert $vector, $value, $index
vectorshuffle $vector1, $vector2, <..$indexes>
```

Read a lane, copy a vector with one lane replaced, and select lanes of two
vectors by constant indexes, where lanes of the second vector follow the lanes
of the first one. The result is undefined when `$index` is not an index of a
lane. Correspond to LLVM's
[extractelement](http://llvm.org/docs/LangRef.html#extractelement-instruction),
[insertelement](http://llvm.org/docs/LangRef.html#insertelement-instruction) and
[shufflevector](http://llvm.org/docs/LangRef.html#shufflevector-instruction).

### sizeof

``` text
sizeof[$type]
```

Returns a size of given type.

### classalloc

``` text
classalloc @$name
```

Roughly corresponds to `new $name` in Scala. Performs allocation without
calling the constructor.

### lambda

``` text
lambda[@$trait1, ..., @$traitN; "$samSig"; $captureTy1, ..., $captureTyK; "$bridgeSig1"; ...; reflective "$reflectiveSig"] @$impl($capture1, ..., $captureK)
```

Creates an instance of a lambda (closure) implementing the single abstract
method `$samSig` of the functional interface `$trait1`. Calling the SAM
method calls the static method `@$impl` with captured values passed as
leading arguments, followed by arguments of the SAM method. The type of
`@$impl` is `($captureTy1, ..., $captureTyK, $samParams...) => $samResult`.

The optional bridge signatures are other methods the lambda implements, such
as the erased methods its SAM overrides or the specialized
`apply$mc..$sp` of `scala.FunctionN`. Each has the arity of `$samSig`; its
arguments are adapted to the SAM parameters and the SAM result to its result
type, by boxing or unboxing primitives to their `java.lang` boxes or by
casting references.

The optional reflective signature has the precise parameter types of the
lambda, e.g. `apply(String)Object` for a `String => Int`. Only reflective calls
of structural types find this method. It is not a part of the lambda's shape
and is linked only when the program calls its signature.

Capture types are normalized: all reference types are passed as
`java.lang.Object`. Lambdas of the same shape (interfaces, SAM and bridge
signatures, and capture types) share an abstract *shape class* holding the
captures, synthesized by the linker; it is never emitted by the compiler. The static type of the result is the functional
interface `$trait1`.

How lambdas are materialized depends on the build mode:

-   In `release-fast` and `release-full` every implementation gets a
    dedicated subclass of the shape class, named after the enclosing class
    (`Enclosing$$Lambda$$N`), whose SAM method calls `@$impl` directly. It
    allows the optimizer to devirtualize and inline calls through
    higher-order functions, the same way it did for anonymous classes.
-   With source-level debugging enabled the other modes give every
    implementation a dedicated subclass as well, at the position of `@$impl`,
    so that stack traces and debuggers show and step through it.
-   Otherwise, in `debug` and `release-size` all lambdas of a shape share one
    subclass of it (`Shape$Fn`), whose SAM method calls `@$impl` through a
    function pointer stored in the lambda, which reduces the number of classes
    and code size. Lambdas whose reflective signature is called get a
    dedicated subclass here as well.

Optimizer treats lambdas like any other allocation: when a lambda does not
escape, calls to its SAM method are devirtualized and the allocation is
removed. Non-capturing lambdas are never allocated at runtime, each
`@$impl` gets a statically allocated instance. Identity of lambdas is not
specified, as on the JVM.

In release modes a whole-program escape analysis (`LambdaEscapeAnalysis`)
finds capturing lambdas which provably do not escape the method creating
them; these are allocated in a stack slot of that method. It is enabled by
default and can be turned off with `OptimizerConfig.stackAllocateLambdas`.
One-shot continuations (virtual threads) run on their own stacks, which
never move. Multi-shot continuations resume suspended stack fragments at a
different address, so when they are linked such lambdas use the stack only
when created outside of a multi-shot continuation boundary (checked at
runtime).

### field

``` text
field[$type] $value, @$name
```

Returns a pointer to the given field of given object.

### method

``` text
method[$type] $value, @$name
```

Returns a pointer to the given method of given object.

### dynmethod

``` text
dynmethod $obj, $signature
```

Returns a pointer to the given method of given object and signature.

### as

``` text
as[$type] $value
```

Corresponds to `$value.asInstanceOf[$type]` in Scala.

### is

``` text
is[$type] $value
```

Corresponds to `$value.isInstanceOf[$type]` in Scala.

## Values

### Boolean

``` text
true
false
```

Corresponds to LLVM's `true` and `false`.

### Zero and null

``` text
null
zero $type
```

Corresponds to LLVM's `null` and `zeroinitializer`.

### Integer

``` text
Ni8
Ni16
Ni32
Ni64
```

Correponds to LLVM's integer values.

### Float

``` text
N.Nf32
N.Nf64
```

Corresponds to LLVM's floating point values.

### Struct

``` text
struct @$name {..$values}`
```

Corresponds to LLVM's struct values.

### Array

``` text
array $ty {..$values}
```

Corresponds to LLVM's array value.

### Vector

``` text
vectorvalue $ty <..$values>
```

Corresponds to LLVM's vector value, all lanes have to be constants.

### Local

``` text
%$name
```

Named reference to result of previously executed instructions or basic
block parameters.

### Global

``` text
@$name
```

Reference to the value of top-level definition.

### Unit

``` text
unit
```

Corresponds to `()` in Scala.

### Null

``` text
null
```

Corresponds to null literal in Scala.

### String

``` text
"..."
```

Corresponds to string literal in Scala.

## Attributes

Attributes allow one to attach additional metadata to definitions and
instructions.

### Inlining

#### mayinline

``` text
mayinline
```

Default state: optimiser is allowed to inline given method.

#### inlinehint

``` text
inlinehint
```

Optimiser is incentivized to inline given methods but it is allowed not
to.

#### noinline

``` text
noinline
```

Optimiser must never inline given method.

#### alwaysinline

``` text
alwaysinline
```

Optimiser must always inline given method.

### Target features

``` text
target-features(..$names)
```

The method is compiled for CPUs that have the given features, in addition to the
ones of the target. It is never inlined into methods that lack any of them.
Corresponds to LLVM's `"target-features"` function attribute.

Compiler plugins emit names with the architecture as a prefix, e.g.
`"aarch64.sha2"` or `"x86.sse4.1"`. The linker replaces them with names of LLVM,
and leaves out the features of other architectures and the ones that every CPU
of the target has. A name without such a prefix is used on every architecture.

### Linking

#### link

``` text
link($name)
```

Automatically put `$name` on a list of native libraries to link with if
the given definition is reachable.

#### pin

``` text
pin(@$name)
```

Require `$name` to be reachable, whenever current definition is
reachable. Used to introduce indirect linking dependencies. For example,
module definitions depend on its constructors using this attribute.

#### pin-if

``` text
pin-if(@$name, @$cond)
```

Require `$name` to be reachable if current and `$cond` definitions are
both reachable. Used to introduce conditional indirect linking
dependencies. For example, class constructors conditionally depend on
methods overridden in given class if the method that are being
overridden are reachable.

#### pin-weak

``` text
pin-weak(@$name)
```

Require `$name` to be reachable if there is a reachable dynmethod with
matching signature.

#### stub

``` text
stub
```

Indicates that the annotated method, class or module is only a stub
without implementation. If the linker is configured with
`linkStubs = false`, then these definitions will be ignored and a
linking error will be reported. If `linkStubs = true`, these definitions
will be linked.

### Class hierarchy

#### final

``` text
final
```

On a class or module: no class, in any compilation unit, extends it. The
compiler emits it for final, module and anonymous classes. On a method: no
subclass, in any compilation unit, overrides it. The compiler emits it for
final methods and for methods of final classes. On a field: the field is
assigned only during initialization.

The toolchain may call such methods directly and test the type of such
classes by identity without knowing the rest of the program, so the attribute
must never be emitted for a definition that can be extended or overridden.
Definitions without it are treated as extensible.

#### sealed

``` text
sealed
```

All direct subclasses of the attributed class or trait are defined in the
same source file. Subclasses of those subclasses may be defined elsewhere
unless they are final or sealed themselves.

### Misc

#### dyn

``` text
dyn
```

Indication that a method can be called using a structural type dispatch.

#### pure

``` text
pure
```

Let optimiser assume that calls to given method are effectively pure.
Meaning that if the same method is called twice with exactly the same
argument values, it can re-use the result of first invocation without
calling the method twice.

#### extern

``` text
extern
```

Use C-friendly calling convention and don't name-mangle given method.

#### override

``` text
override(@$name)
```

Attributed method overrides `@$name` method if `@$name` is reachable.
`$name` must be defined in one of the super classes or traits of the
parent class.
