# Problem specification

## D1: the lock word holds addresses and counters

**Required behaviour:** on every target the lock word uses bits 0-1 as a tag (unlocked,
lightweight-locked, monitor-locked) and at most bit 2 for one extra flag. No owner, no recursion
count, no monitor pointer. Bits 3 and up stay zero (reserved: 3-31 identity hash, 32-63 class
reference). Java monitor semantics are unchanged: mutual exclusion, reentrancy, `wait`/`notify`,
interruption, `IllegalMonitorStateException` for non-owners, `Thread.holdsLock`.

**Current behaviour:** see `evidence.md`.

**Public description (JEP 450 "Locking", as relayed in the task brief):** ownership of a
lightweight lock is recorded outside the header in a small per-thread list of held objects;
recursion is the object appearing again; contention, wait/notify or a full list inflate to a
monitor; the monitor is found through a table keyed by the object.

**To be designed by us:** where the per-thread list lives and how virtual threads carry it;
recursion and overflow; how a contender that cannot identify the owner gets the lock inflated;
the table (structure, concurrency, removal, lookup cache); GC integration for Immix, Commix and
Boehm; wait/notify, interruption, thread exit; 32-bit targets.

**Fix requirements:** existing monitor, thread, virtual-thread and JSR166 tests keep passing;
monitors of static objects stay alive; monitors of dead objects become collectable; no object is
kept alive by lock bookkeeping longer than its lock is held.
