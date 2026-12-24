# Clean-room task: `java.util.IdentityHashMap` without a wrapper per operation

Fresh implementer: run `/jdk-clean-room implement identity-hash-map` before anything else. That
loads the rules and turns on the source guard. If the skill can't be loaded in your session, read
`.claude/skills/jdk-clean-room/SKILL.md` and `reference/sources.md` and follow them by hand. Then
read every file in this folder.

| File | Purpose |
|---|---|
| `README.md` | The task, task-specific constraints, acceptance criteria |
| `evidence.md` | Facts from our own code, our tests, and black-box runs on a JVM |
| `problem-spec.md` | Behaviour-only description of what is required |
| `sources.md` | Task-specific allowed sources (extends the skill's `reference/sources.md`) |
| `provenance-log.md` | Your audit trail; you fill it in |

## Spec-writer statement

The spec writer is an AI agent session. It is contaminated and must not implement this task:

- An earlier attempt at this change is open as pull request 5805. A maintainer wrote on it that the
  implementation tracks OpenJDK's class too closely. The spec writer read the review comments of
  that pull request. One comment lists the details that looked like OpenJDK, and automated review
  comments quote a few lines of the earlier attempt.
- The spec writer did not open OpenJDK sources, the earlier attempt's source file, or its diff.
- The spec writer read the public Java SE 21 API page of the class, which also carries an
  implementation note about the table layout. The note is not repeated here.

This spec intentionally describes only behaviour and problems and contains no solution details. It
names no constants, no hash function, no growth rule and no table layout. If you want something
clarified, ask for a clarification of behaviour; the answer will be added to `problem-spec.md`.

As with any AI model, neither session can rule out that its training data contained OpenJDK code.
That is why the rules below ask for a design of your own with written reasons, and why a reviewer
who writes no code checks the result afterwards.

## Task

1. Before you write code, write at least two structurally different designs into
   `provenance-log.md` and say which one you pick and why. "Structurally different" means a
   different answer to "where do keys, values and entries live, and how is one found", not a
   different constant. Derive initial sizing, growth, hashing, removal and iteration from the
   requirements in `problem-spec.md` and from measurements, and write each reason down.
2. Write the tests for D2 to D8 first and see the ones marked "fails on main" fail on the current
   code.
3. Rewrite `javalib/src/main/scala/java/util/IdentityHashMap.scala`. Prefer the simplest design that
   meets the requirements. A small amount of speed is a good price for simpler code.
4. Add `"IdentityHashMap"` to the maps that `benchmarks/src/main/scala/jsr166/MapMicro.scala` runs,
   so that the change can be measured with the existing harness. Keep its other settings.
5. Fill in `provenance-log.md` as you go.

## Constraints

- Do not open pull request 5805, its diff, its comments, or the branch
  `perf/identity-hashmap-open-addressing` in any repository.
- Do not open the Java SE API page of `IdentityHashMap`. Everything it specifies is in
  `problem-spec.md`.
- Keep the public API and the class's parents (`AbstractMap`, `Map`, `Serializable`, `Cloneable`)
  as they are on `main`. Binary compatibility checks must stay green.
- The file on `main` is a port from Scala.js. Keep its header line while parts of that port remain.
- The code must compile with Scala 2.12, 2.13 and 3, and be formatted with `./scripts/scalafmt`.
- Comments say why, briefly. No comments about this process in product code.

## Acceptance criteria

- `IdentityHashMapTest`, `MapFailFastTest`, `CollectionsTest` and the other `java.util` map tests
  pass on Scala Native with Scala 2.12, 2.13 and 3.
- The new tests that don't depend on Scala Native specifics also pass on the JVM (`testsJVM3`), which
  is the cross-check that the expectations match Java.
- Existing expectations in tests are not weakened or removed.
- `get`, `containsKey` and `remove` allocate nothing on the heap; `put` of an existing key allocates
  nothing.
- `MapMicro` for `IdentityHashMap` is not slower than `main` at any size, and faster at the sizes
  where the map no longer fits in the smallest table.
- `provenance-log.md` is complete.

## Useful commands

```bash
sbt "tests3/testOnly *.IdentityHashMapTest *.MapFailFastTest *.CollectionsTest"
sbt "testsJVM3/testOnly *.IdentityHashMapTest *.MapFailFastTest"
sbt "benchmarks/run MapMicro -p map=IdentityHashMap -wi 3 -i 5 -f 1"
```
