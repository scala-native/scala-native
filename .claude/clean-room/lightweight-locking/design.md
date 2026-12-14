# Design: lightweight locking

## Lock word

| bits | meaning |
|---|---|
| 0-1 | tag: `00` unlocked, `01` lightweight-locked, `10` monitor-locked |
| 2 | contended: a thread waits for a lightweight lock; its owner inflates on exit |
| 3+ | zero |

Same encoding on 32-bit targets: nothing in the word depends on the pointer size, so there is one
code path and the 24-bit owner truncation of the old 32-bit layout disappears.

## Lock stack (per logical thread)

`LockStack`: a heap object with `slots: Array[Object]` (8, doubled on demand), `top`, the owning `Thread` and a small
monitor cache. One per `NativeThread` (platform threads) and one per virtual thread (a field of the
runtime `VirtualThread` trait), so it travels with the virtual thread across yields and carriers.

Reached through a new TLS slot `currentLockStack`, a cache of "the lock stack of `currentThread`":
`scalanative_assignCurrentThread` (every mount, unmount, bind, rebind from C) resets it to null and
the next monitor operation resolves it again from `currentThread`/`currentNativeThread`. The fast
path costs one TLS read, as before.

No lock stack (thread not adopted yet, `currentNativeThread == null`): the thread never takes
lightweight locks, it inflates and owns the monitor by its `Thread` identity.

- Enter: `CAS 0 -> 1`, push. Exit: object on top, not below: `CAS 1 -> 0`, pop.
- Recursion: the object is pushed again; no header change. Exit pops; the header is released only
  when the object no longer appears in the stack.
- Fast paths (measured, see Results): enter checks the top of the lock stack first (recursion
  without touching the header), then reads the lock word with a plain load and tries the CAS only
  when it reads unlocked. A failed CAS is expensive here (the variant without the read was about
  16 ns slower per inflated enter) and for a monitor it always fails. A plain read of `10` goes straight
  to the monitor, which refuses the operation if it was deflated since; any other value is
  confirmed by the CAS or re-read atomically out of line. Exit
  pops recursive and nested entries inline. The per-thread monitor cache is probed inline;
  only a miss calls into the table.
- Unstructured exit (object not on top): the entry is removed where it is.
- Full stack: it grows before the lock is taken. Recursive entries are counted in the slot of the
  object and take no room.
- Thread exit while holding lightweight locks: the header stays locked forever, as a monitor owned
  by a dead thread does.

Invariant: an object is in a thread's lock stack iff that thread holds it lightweight. Only the
owner turns `01` into `10`, and it removes its entries when it does.

## Contention

A contender cannot name the owner. It spins briefly, then sets the contended bit (`1 -> 5`) and
polls with backoff (virtual threads yield). The owner's exit CAS `1 -> 0` fails, so it inflates:
creates the monitor already owned by itself, publishes it, then leaves through the monitor's exit
protocol. The contender sees tag `10` and queues on the monitor. A contender that finds the word
unlocked takes it directly as a monitor (`0 -> 2`), so later contention uses the monitor queue.

## Monitor table

`MonitorTable`: chained hash table `Array[ObjectMonitor]`, keyed by the identity hash, the chain
link is a field of the monitor. Lookups are lock-free; a miss is retried under the table's spin
lock (a concurrent resize can hide an entry). Writers hold the spin lock. The lock is never held
across an allocation: the collector's weak-reference callback runs inside allocations and may use
monitors.

A monitor refers to its object through a `WeakReference` (heap objects) or strongly (static
objects: classes, string literals, constant modules, which never die). Entries whose reference was
cleared are dropped when their bucket is touched, when the table would grow and by the first
inflation after a collection.

## Deflation

A monitor reached only through the table is marked by the collection that finds its object dead,
and freed by the next one at the earliest. With monitors kept for the life of their object the
heap grew with every batch of short-lived objects that were waited on. So an idle monitor is
turned back into an unlocked lock word by its owner, at the exit that would release it.

- Idle: the owner is at its last exit, no thread is queued (entry list, successor, starving
  thread) and no thread is inside `wait`. Waiters are counted from before they release the monitor
  until they own it again; the count is written by the owner only.
- With the table lock held, without allocating or loading a module: the owner field is set to the
  monitor itself, the monitor is unlinked from its bucket (its own link stays, for lock-free
  readers that are at it) and the lock word is set to unlocked.
- The mark is terminal. Every acquisition is a CAS of the owner field from null, so a deflated
  monitor is never taken again. A thread that reached it earlier, through the table or its
  per-thread cache, gets a refusal from `enter` and starts again from the lock word; one that
  queued in the meantime sees the mark before it parks and is woken by the deflating thread.
  A table lookup that finds nothing means the same.
- A contended monitor is kept for 16 uncontended exits: deflated at once, its contenders would
  poll the lock word and inflate it again. Contenders reset the count when they queue.
- `exitContended` does not deflate: it has just inflated the lock for a contender that polls.

Publication: insert into the table and store the tag while holding the table lock, so a `10` word
always has an entry.

Per-thread cache: 8 direct-mapped `ObjectMonitor` slots in `LockStack`, validated by the monitor's
reference to its object (a cleared reference never matches a new object at the same address).

Inflating allocates first (monitor, weak reference, table room), then commits without allocating;
nested monitor operations run by an allocation see a consistent state.

## GC

- Lock stacks and the table are ordinary heap objects reachable from `NativeThread`/virtual thread
  objects and a module field: Immix, Commix and Boehm trace them like anything else.
- Lock words contain no reference: `Marker_markLockWords`, `Field_isInflatedLock`,
  `Field_allignedLockRef` and the static lock-word root provider are removed. Built with
  `-DGC_ASSERTIONS`, the Immix and Commix markers abort when the lock word of an object they mark,
  or of its class, has a bit above bit 2 set (nativelib defines `NDEBUG`, so `assert` is inert).
  Boehm has no such check; there only the unit tests read lock words.
- Liveness: object alive -> weak reference intact -> entry stays -> monitor alive. Object dead ->
  reference cleared by the collection -> entry dropped lazily -> monitor collectable.

## wait / notify / interruption

`wait` by a lightweight owner inflates its own lock (recursion = entries - 1) and proceeds in
`ObjectMonitor.waitImpl`, unchanged, as are interruption and the virtual-thread hooks.
`notify` on a lightweight lock held by the caller is a no-op (waiting requires a monitor).
Non-owners get `IllegalMonitorStateException`.

## Bits used

3 (tag + contended).

## Results (2026-11-25, macOS arm64, debug, multithreaded)

`tests3/testFull`: Immix 22903 passed, Commix 22903 passed, Boehm 22908 passed; 0 failed.
The same suite with `-DGC_ASSERTIONS` (lock word check live): Immix 22903, Commix 22903 passed.
Negative check: an object with bit 3 set in its lock word aborts the next collection on both.
Single-threaded Immix smoke (`javalib.lang.*`, monitor tests, `HashMapTest`): 628 passed, 6
failed, all `ProcessTest` cases that start a thread through `scala.sys.process`.

After the fast-path tuning the three `tests3/testFull` runs were repeated (Immix and Commix with
`-DGC_ASSERTIONS`, Boehm without): 22903, 22903 and 22908 passed, 0 failed. The single-threaded
Immix smoke run was repeated with the same six `ProcessTest` failures (748 passed of 807). The
negative check was not repeated (the C code is unchanged). All test runs are debug builds.

`MonitorBench.scala`, release-fast, Immix, one thread, best of 7, minimum of five alternating
runs, machine load average 13-25 (numbers are indicative only), ns per iteration:

| case | base 9906d089a | before tuning (d03b3f9ac) | this branch |
|---|---|---|---|
| lightweight enter+exit | 5.96 | 5.46 | 5.97 |
| two nested locks | 11.61 | 12.75 | 12.08 |
| recursive, depth 2 | 28.42 | 29.15 | 10.10 |
| inflated monitor enter+exit | 29.09 | 35.40 | 12.02 |

Tried and dropped: CAS without the read, dispatching on the value the failed CAS saw (inflated
27 ns); a per-depth "last released" hint to skip the read when relocking (lightweight 6.9 ns);
inlining the monitor enter/exit into the fast path (lightweight 7.4-8.7 ns).

## Open risks

- Spec writer and implementer were the same (uncontaminated) session, not two as the skill
  prescribes.
- Inflated monitors cost a cache probe per enter and exit, a table lookup on a miss.
- Lightweight enter+exit pays about 0.5 ns for that read and the recursion check.
- A recursive enter of an object that is not on top of the lock stack (`a{b{a}}`) runs out of
  line: slower, not incorrect.
- The benchmark is single-threaded: the cost of read-then-CAS when a lock moves between threads
  is not measured.
- Not built or run: Windows, 32-bit targets, GC `none`, Scala 2.12/2.13 test suites.
- Stores into the lock stack and the table are plain stores; a generational collector needs its
  write barrier there.

## Not risks

Only code the runtime and the compiler emit counts; misuse through unsafe access does not.

- Plain read of the lock word before the CAS. The runtime is the only reader. The word only ever
  holds 0, 1, 2 or 5 and is written whole, so a racing read returns one of them, possibly stale.
  Stale unlocked: the CAS fails and the slow path reads atomically. Stale lightweight: the slow
  path reads atomically. Stale inflated: the monitor is gone from the table or refuses the
  operation, and the slow path reads atomically.
  No loop waits on the plain read, so a hoisted or merged load cannot hang a thread.
- Unbalanced or unstructured exits. Every enter and exit is emitted by the compiler for a
  `synchronized` block (`LazyVals` uses the same construct), so they are balanced and LIFO per
  logical thread, also across virtual thread unmounts. The out-of-line handling is defensive.
- Stack overflow while the MonitorTable spin lock is held. `StackOverflowError` is not thrown at
  the faulting instruction: the signal handler sets a pending flag and the error is raised by a
  poll at the entry of recursive methods. `Lower.shouldGenerateStackOverflowChecks` emits no poll
  for `scala.scalanative.runtime.monitor.*`, and the only other code run under the lock,
  `WeakReference.get`, is not recursive (checked in the binary: no poll in `insertLocked`,
  `purgeLocked`, `rehashLocked`, `lookup`, `lockInflated`, `inflateOwned`). An overflow there is
  raised after the unlock, or is the unrecoverable kind that ends the process.
- Recursion by a thread without a NativeThread (external thread being adopted). Not introduced
  here: the base has the same `currentNativeThread != null` guard in the thin-lock path and in
  `ObjectMonitor.enter` (#5121), because before the provisional bind such a thread is seen as
  `MainThread` and must not pass for its owner. A nested enter of one object in that window
  blocks on itself in both versions. The window is `Thread.adoptExternalThread` up to
  `bindExternalThread`: a `Thread` and a `PosixThread`/`WindowsThread` are constructed, no
  `synchronized` block is entered on those paths.
