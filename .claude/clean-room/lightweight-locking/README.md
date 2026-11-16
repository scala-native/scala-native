# Clean-room task: lightweight locking (lock state in 3 header bits)

Run `/jdk-clean-room implement lightweight-locking` first; it loads the rules and the source guard.

| File | Purpose |
|---|---|
| `README.md` | The task, constraints, acceptance criteria |
| `evidence.md` | Facts from our own code |
| `problem-spec.md` | What the lock word must and must not contain; open design questions |
| `design.md` | The implementer's own design (written after the spec, before the code) |
| `sources.md` | Allowed sources |
| `provenance-log.md` | Audit trail |

## Spec-writer statement

Spec writer and implementer are the same session. It never viewed OpenJDK/HotSpot sources (the guard
was active from the first tool call). The spec states only the goal as given by the public JEP 450
"Locking" prose relayed in the task brief; every mechanism in `design.md` is our own.

## Task

1. Replace the thin/inflated lock word (owner address, recursion count, `ObjectMonitor` pointer) with
   a 2-bit tag plus at most one extra bit; the rest of the word stays zero.
2. Record lightweight-lock ownership per logical thread; find monitors through a table.
3. Remove the collectors' knowledge of the old layout.
4. Add a check that no lock word ever has a bit above bit 2 set.
5. Microbenchmark the uncontended path, old vs new.

Out of scope: class pointer compression, identity hash, generational GC, merging header words.

## Acceptance criteria

- Lock word of every object only ever has its low 3 bits set (assertion/debug check).
- Monitor, thread, virtual-thread and JSR166 tests pass in multithreaded builds with Immix, Commix
  and Boehm; single-threaded builds build and pass a smoke subset.
- `provenance-log.md` complete.

## Useful commands

```bash
sbt "tests3/testOnly scala.scalanative.runtime.monitor.*"
SCALANATIVE_GC=commix sbt "tests3/testFull"
```
