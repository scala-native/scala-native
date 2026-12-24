# Sources for this task

The generic lists in `.claude/skills/jdk-clean-room/reference/sources.md` apply. This file adds what is
specific to the task.

## Allowed

| Source | Notes |
|---|---|
| This repository on `main` | Ours. `HashMap.scala`, `AbstractMap.scala`, `Map.scala`, the tests and the benchmarks are the natural starting points |
| `problem-spec.md`, `evidence.md` in this folder | Replaces the API page of the class |
| Black-box runs on a JVM | Calling the public API and looking at results is fine. No debugger, decompiler or reflection into private fields |
| General computer science literature on hash tables | Facts and algorithms in prose, for example textbooks and papers |
| Permissively licensed libraries, for ideas | The contributor allowed Netty and other libraries under Apache-compatible licences. Conditions below |

Conditions for permissively licensed libraries:

1. Write your own candidate designs into `provenance-log.md` first. Open a library only for a concrete
   question that is still open afterwards.
2. Log the file, the version or commit, its licence, and what you took from it.
3. Check that the file itself isn't derived from OpenJDK: header, comments, commit notes. If a
   comment says that a part follows the JDK, don't use the file.
4. Take ideas, not code. `docs/contrib/contributing.md` accepts copied code only from Scala.js and
   Apache Harmony, case by case and with their licence headers.

The spec writer searched these files for licence headers and for references to the JDK, without
studying them:

| File | Licence header | Result |
|---|---|---|
| Netty 4.1, `KObjectHashMap.template` | Apache-2.0 | **Don't open.** A comment on its removal routine says that the JDK's `IdentityHashMap` uses the same one |
| Guava, `CompactHashMap.java` | Apache-2.0 | no such reference; may be used for ideas |
| Agrona, `Object2ObjectHashMap.java` | Apache-2.0 | no such reference; may be used for ideas |
| fastutil, `OpenHashMap.drv` | Apache-2.0 | no such reference; may be used for ideas |
| Apache Harmony, `IdentityHashMap.java` | Apache-2.0 | permitted by `contributing.md`, but not needed. If you use it, say so and keep its header |

## Prohibited, in addition to the generic list

- Pull request 5805, its diff and comments, and the branch `perf/identity-hashmap-open-addressing`.
- The Java SE API page of `IdentityHashMap`, because it carries an implementation note.
- Netty's `KObjectHashMap` and the classes generated from it.
- Any port of OpenJDK's `IdentityHashMap` in another language or project.
