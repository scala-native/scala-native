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

`LockStack`: a heap object with `slots: Array[Object]` (8), `top`, the owning `Thread` and a small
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
- Unstructured exit (object not on top): the entry is removed where it is.
- Full stack: the lock being taken is inflated (unlocked: straight to a monitor; recursive: the
  thread's own lightweight lock is inflated).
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
cleared are dropped when their bucket is touched and when the table would grow. Monitors are never
deflated (as today); a monitor lives as long as its object.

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

`MonitorBench.scala`, release-fast, Immix, one thread, best of 7, three alternating runs, machine
load average about 40 (numbers are indicative only), ns per iteration:

| case | base 9906d089a | this branch |
|---|---|---|
| lightweight enter+exit | 6.2-6.3 | 5.4-5.6 |
| two nested locks | 11.9-12.2 | 12.6-12.8 |
| recursive, depth 2 | 29.6-30.3 | 30.0-30.7 |
| inflated monitor enter+exit | 28.1-29.6 | 35.9-37.9 |

## Open risks

- Spec writer and implementer were the same (uncontaminated) session, not two as the skill
  prescribes.
- An exit of a lock the thread does not hold is ignored, as before.
- A thread without a NativeThread (external thread being adopted) that enters the same object
  twice is not counted as recursive by `ObjectMonitor.enter`; the old code deadlocked there.
- A stack overflow while the MonitorTable spin lock is held leaves it locked.
- Inflated monitors cost a cache or table lookup per enter and exit.
- Exits and recursive enters below the top of a non-trivial lock stack run out of line.
- Not built or run: Windows, 32-bit targets, GC `none`, Scala 2.12/2.13 test suites.
- Stores into the lock stack and the table are plain stores; a generational collector needs its
  write barrier there.
