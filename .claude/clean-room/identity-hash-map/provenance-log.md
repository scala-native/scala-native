# Provenance log

Implementer session link: none (the local agent session had no public link)
Task pack commit: f959e18

Guard: the skill was not in the implementer session's list of skills, so its hook was not active. The
instructions were followed by hand, as the README allows. Run by hand on the example command, the guard
script refuses it (exit code 2).

| When | Source (URL / path / revision) | Allowed category | Used for |
|---|---|---|---|
| 2026-12-24 | This repository at `f959e18`: `java.util` collections of the javalib, their tests, `benchmarks`, `project` | ours | Conventions, current behaviour, baseline numbers |
| 2026-12-24 | This task folder and the skill's `SKILL.md` and `sources.md` | task pack | Requirements and rules |
| 2026-12-24 | Two small test programs of my own, run on the installed JDK 21 (public API only, results only) | black-box runs | Expectations of the shared tests, see "Black-box results" |
| 2026-12-24 | General knowledge: multiplicative hashing with the golden ratio (Knuth, *The Art of Computer Programming*, vol. 3, section 6.4), from memory | general knowledge | `bucketFor` |
| 2026-12-24 | Second session, see "Changes after review": this repository, this task folder and the review findings in its task message | ours, task pack | The changes |
| 2026-12-24 | Second session: small test programs of its own, run on the installed JDK 21 (public API only, results only), and arithmetic on `bucketFor` | black-box runs | Which view methods call `remove(key)`, how often `replaceAll` misplaces a value, bulk removal, D9 |

No library source, web page or API page was opened, in either session. The checkouts of other libraries that
were available were not needed and stayed closed.

## Design notes

### Candidate designs

Written before any code, and before any library was opened. Sizes assume 64-bit references and
the 16-byte allocation alignment of Immix and Commix. The object header takes 8 bytes, or 16 when it
has a separate lock word; "x / y bytes" gives both cases.

For comparison, `main` allocates per mapping an `IdentityBox` (16 / 32 bytes) and a `HashMap.Node` with
five fields (48 / 64 bytes), plus the table slot.

What the requirements ask of any design:

- D4 is the hardest one. An entry must follow its mapping when the map changes, must remember the last
  value after the mapping is gone, even if that value was stored by `put` long after the entry was
  handed out, and must not write into a new mapping of the same key. So an entry has to be tied to
  *the mapping*, not to its key and not to a place in a table.
- D8 asks that an allocation never happens in the middle of a change.
- D1 asks for no allocation in lookups and removals, and for cheap small maps.
- D9 asks that a constant step between hashes doesn't pile up keys.

**Design A: buckets of linked mappings.** A table of references. Each mapping is one object with key,
value and the next mapping of its bucket. That object is also the `Map.Entry` the views hand out. The
bucket comes from the hash; a lookup walks the chain and compares keys with `eq`.

- D4, D5: nothing to do. The entry is the mapping. Unlinking leaves its key and value alone, a write to
  it can't reach the map any more, and a key that is added again gets a new object.
- D8: `put` creates the object, then, if needed, the bigger table, and only then changes anything.
  Moving mappings to the bigger table only changes links. Removal only changes links.
- D9: a full bucket slows down only the keys of that bucket, for present and for missing keys.
- Memory per mapping: 32 / 48 bytes and one table slot at one mapping per bucket, so 40 / 56 bytes
  against 72 / 104 on `main`. Iterating over entries allocates nothing per entry.
- Cost: a lookup reads one object per compared key, and an insertion allocates one object.

**Design B: keys and values in flat storage.** Open addressing. Keys and values are in one array or in
two parallel arrays, there is no object per mapping, and a lookup probes neighbouring slots.

- Memory per mapping: 16 bytes divided by the load, so 21 to 32 bytes or more. No allocation per
  insertion, and a present key is often found without touching another cache line. The fastest one for
  `get`, `put` and for building small maps.
- D4 doesn't fit. An entry object has to be created by the iterator. A slot number doesn't identify the
  mapping, because growing and closing gaps move mappings. The key doesn't identify it either, because
  the key can be removed and added again. The entry also can't know the last value when `put` and
  `remove` happened behind its back. To meet D4 the map would have to keep track of the entries it
  handed out, for example by storing the entry object in the value's slot from then on. Then every read
  of a value has to test for that, and `equals`, `hashCode` and `forEach` over entries turn the map into
  design A anyway.
- Removal has to leave a marker or move later mappings into the gap, and an iterator that removes has
  to cope with mappings that move across its position. Probing is the scheme that suffers most from
  D9, for missing keys above all, so it needs a low load or a strong hash.

**Design C: open addressing over mapping objects.** A table of references to mapping objects with key and
value, no link. Collisions go to the next free slot.

- D4, D5 as in A. The object is one field smaller: 32 bytes with either header.
- The table must stay partly empty, so it takes 12 to 32 bytes per mapping. In total that is about what
  A needs.
- Removal and removal through an iterator have the problems of B, and a lookup has the extra read of A.

**Design D: dense storage in insertion order with an index.** Mappings are appended to arrays; a second
table of `Int` maps hashes to positions.

- Iteration is a linear scan, and lookups are as in B with one more step.
- Positions are reused after compaction, so D4 is as hard as in B. Two structures have to be kept
  consistent for D8. More parts than the other designs, and iteration speed isn't what issue 5760 is
  about.

**Choice: A.** It meets D4, D5 and D8 by its structure instead of by extra code, removal is a few lines, and
it halves what `main` allocates per insertion. B would be faster for lookups in some cases, but
only by giving up a requirement or by adding the bookkeeping described above; C and D cost more code
than A without a clear gain in memory. The task prefers simpler code over a small amount of speed.

Left to measurement: how many mappings per bucket before the table grows, the size of the first table and
when it is allocated, and the hash.

### Decisions

All measurements are from one machine with 4 cores that also ran another build at times, with Scala 3,
Immix and release-fast unless noted. `main` and the variants ran in turn, in several rounds. Differences
below about 10 % mean nothing.

**Entries.** The node is the entry, for the reasons given under design A. After a removal the node keeps
key and value (D4, D5), but its link is cleared, so an entry somebody still holds doesn't keep other
mappings alive. `clear()` drops the table and doesn't visit the nodes: a held entry can then keep the
rest of its former bucket alive, as on `main`. Visiting every node only for that case isn't worth it.

**Insertion order of steps.** The node is allocated first, then the bigger table, and only then is anything
linked (D8). Removal allocates nothing.

**Hash.** Identity hash codes on Scala Native are addresses. The low four bits don't vary, and objects
allocated in a row have a constant distance. Multiplying by 2^32 / golden ratio and taking the highest
bits uses every bit that varies and spreads most evenly spaced sequences well. D9 below has the numbers and
the exceptions.

**Growth: one mapping per bucket.** A table slot is 4 to 6 times smaller than a node, so more slots are
cheap, but they have to be cleared, and an iteration visits them all. I compared growing at 1 and at
0.75 mappings per bucket (median of three rounds). 0.75 was clearly better for lookups in big tables that
are nearly full at 1:

| Mappings, present key | `main` | grow at 1 | grow at 0.75 |
|---|---|---|---|
| 15000 | 21.8 ns | 20.2 ns | 11.3 ns |
| 120000 | 49.2 ns | 19.6 ns | 12.7 ns |

1 was better for building and iterating such tables (120000 mappings: 6.4 ms against 7.7 ms, and 1.7 ms
against 2.0 ms), needs less memory, and needs no second constant or threshold field. With 1, every
operation at every measured size was still faster than on `main`, so the simpler rule won. If lookups
in big maps turn out to matter more, this is the one place to change.

**First table: 8 buckets, allocated by the constructor.** Create a map, insert n keys, look each up, in ns,
best of four rounds:

| n | 0 | 1 | 3 | 6 | 8 | 14 | 28 |
|---|---|---|---|---|---|---|---|
| `main` | 24.8 | 28.6 | 58.0 | 109 | 143 | 296 | 609 |
| 4 buckets | 10.3 | 19.0 | 35.5 | 79.5 | 95.3 | 173 | 364 |
| 8 buckets | 11.6 | 20.9 | 37.6 | 61.2 | 79.8 | 157 | 342 |
| 16 buckets | 24.3 | 35.0 | 39.6 | 64.8 | 81.0 | 134 | 319 |

8 costs almost nothing for an empty map and saves the first growth of a small one. Allocating the table
with the first insertion could only save about 10 ns for maps that stay empty and would add a case to
every method, so it was left out.

**Expected size.** It becomes the number of buckets, rounded up to a power of two, between 2 (the hash
needs at least one bit) and 2^30 (the largest power of two an array can have). A hint that is too big for
the heap gives an `OutOfMemoryError`. `main` threw `NegativeArraySizeException` for `Int.MaxValue`.

**Iteration.** The iterator looks for the next node in `hasNext()` and not in advance. So it needs no
special case for its own removals. After `clear()`, `hasNext()` is false unless the iterator already
knew the next node, from an earlier `hasNext()` or as the next one of the bucket. Then it is true, and
`next()` throws `ConcurrentModificationException`. `main` behaves the same way; on JDK 21 `hasNext()` is
false in that case too. My first version counted the remaining mappings instead and always answered `true`
after `clear()`, so I dropped it.

**Fail-fast checks.** Only insertions, removals and `clear()` count as changes. The `forEach` of the views checks
after every callback (D6). `map.forEach` and `replaceAll` go through the entry set and needed no code.

**`equals`.** Compares entry sets for every kind of map, which is the documented behaviour and the one
that the JVM shows. To compare by reference only against another `IdentityHashMap`, change `Map[_, _]` to
`IdentityHashMap[_, _]` in its first case and call `super.equals(o)` in the second.

**`keySet().hashCode()`** has to be the sum of the identity hashes. On `main` it called `hashCode` of the
keys. This isn't listed in `evidence.md`; the new test found it.

### Black-box results on JDK 21

- `equals` and the conditional operations: as listed in `evidence.md`.
- `keySet().hashCode()` is the sum of the identity hashes of the keys.
- An entry stops being usable when other mappings are removed or added, and `getValue` and `setValue` throw
  `IllegalStateException` once the entry was removed through its iterator. D4 asks for more than that, so
  its three tests run on Scala Native only.
- `map.forEach` notices a change made by the only callback, `forEach` of a view doesn't (D6 asks for both).
- After `clear()` during an iteration, `hasNext()` is false and `next()` throws
  `ConcurrentModificationException`.
- The class of a subclass's `clone()` is the subclass. On `main` it is `IdentityHashMap`; left as it is.

### Allocation (D1)

`get`, `containsKey`, both `remove` methods and `put` of a present key allocate nothing. The test
`onlyInsertionsAllocate` checks it. Bytes allocated by filling a map, growing included:

| Mappings | 0 | 1 | 3 | 8 | 16 | 100 | 1000 | 100000 | 100000, size given |
|---|---|---|---|---|---|---|---|---|---|
| `main` | 208 | 272 | 400 | 720 | 1504 | 10512 | 96832 | 10594480 | 9545824 |
| new | 112 | 144 | 208 | 368 | 768 | 5296 | 48480 | 5297360 | 4248624 |

### Speed (D1)

`MapMicro -p map=IdentityHashMap -wi 3 -i 5 -f 1`, `main` and the new class in turn, four rounds, µs/op,
third fastest of the four (lowest to highest):

| Key type | Size | `main` | new | ratio |
|---|---|---|---|---|
| Integer | 36 | 5.61 (5.56 to 5.94) | 2.97 (2.92 to 3.69) | 1.9 |
| Integer | 576 | 149 (141 to 151) | 55.5 (53.0 to 59.4) | 2.7 |
| Integer | 9216 | 3359 (3310 to 3446) | 2077 (1963 to 2095) | 1.6 |
| String | 36 | 10.7 (10.2 to 12.8) | 2.90 (2.74 to 3.01) | 3.7 |
| String | 576 | 237 (230 to 245) | 54.4 (52.3 to 54.6) | 4.4 |
| String | 9216 | 3695 (3602 to 3877) | 1945 (1815 to 1948) | 1.9 |

A temporary benchmark, not part of the change, measured single operations between 10 and 120000 mappings
in three rounds. The new class was faster in every case: lookups 1.2 to 3.8 times, building 1.3 to 2.2
times, iterating 1.04 to 2.2 times (medians; the 1.04 is iterating over 9000 mappings and within the noise).

### Out of memory (D8)

A program with a heap limited to 100 MB inserted 600000 keys next to 0 to 60 MB of other data. The
insertion failed while growing the table (524288 mappings) or while creating a node (448231
mappings). Each time every mapping was found, `size` was equal to the number of iterated mappings, and
later removals and insertions worked. The test suite has no such test, because it would depend on
the heap settings of the run.

### Regularly spaced identity hashes (D9)

Real addresses of objects allocated in a row, for 60 numbers of keys between 4 and about 15000, sized for
one mapping per bucket. The numbers are nodes compared per lookup of a present key / of a missing key, on average,
and the highest average for a present key in any of the cases. Randomly spread hashes would give about
1.35 for present keys.

| Distance between the keys | new: present / missing | highest | `main`'s hash: present / missing | highest |
|---|---|---|---|---|
| 16 to 256 bytes | 1.37 / 0.73 | 3.4 | 7.40 / 8.69 | 103 |
| 16 to 256 bytes, 48 bytes in between | 1.41 / 0.78 | 3.5 | 6.70 / 7.38 | 90.9 |
| 272 to 2048 bytes | 1.33 / 0.69 | 3.0 | 4.21 / 2.70 | 55.8 |
| 2 to 64 KiB | 1.21 / 0.59 | 2.1 | 3.36 / 0.33 | 8.5 |

- So `main` doesn't really meet D9, although the specification says so. This explains part of the speedup above.
- The highest averages in the first two rows are from the second session; the first one had measured 3.0 and 3.1.
  The worst case was 16 keys of 144 bytes (3.42 in the review, 3.41 in the second session), or 16 keys of 96
  bytes with 48 bytes in between.
- Exact arithmetic sequences, averaged over many start addresses, are worse for some distances that are not powers
  of two. For example, 144 divided by the golden ratio is 88.997, almost a whole number, so a few keys
  at that distance stay close together. Real addresses soften this, because the start of a new memory block
  interrupts the sequence.

  | Keys | Distance in bytes | Nodes per present lookup |
  |---|---|---|
  | 8 | 144 | 4.2, and 4.5 when all share one bucket, which 83 % of the start addresses gave |
  | 16 | 144 | 6.4 |
  | 1000 | 2016 | 17.4 |
  | 512 | 7728 | 33.8, at most 36: the worst found for distances up to 8 KiB |
  | 256 | 46368 | 87, at most 128.5: the worst found for distances up to 64 KiB |

- Distances that are powers of two, the case that D9 names, stayed at 2.7 or less in exact arithmetic, for
  every number of keys between 4 and 16384 and distances from 16 bytes to 64 KiB (one start address each).
- Mixing high bits into low ones before the multiplication (`h ^ h >>> 15`, `h ^ h >>> 16`) or dropping the
  constant bits (`h >>> 3`) gave 1.30 to 1.40 for present keys, and the differences in time were within the noise.
  The plain multiplication stayed.

### Tests

New tests on `main`'s class: 7 of 86 failed. Six showed real differences (D1, D2 with keys and with
values, both parts of D3, `keySet().hashCode()`). The seventh relied on the iteration order; that was a
mistake in the test and is fixed. With the new class all pass:

| Run | Result |
|---|---|
| Map, set, `Collections` and `Hashtable` tests of `java.util`, Scala 3, 2.13 and 2.12 | 56, 54 and 54 classes, none failed |
| `IdentityHashMapTest`, `MapFailFastTest`, `CollectionsTest` with Commix, with no GC, and optimized with Immix (Scala 3) | none failed; the reachability test is skipped without a GC |
| The same three classes on JDK 21 | none failed; the three tests for D4 are skipped |

On JDK 21 `replaceAllDetectsChangedMappings` passed only by chance, see "Changes after review".

Not run: Boehm GC, 32-bit targets, Windows, macOS, and the rest of the test suite. The binary
compatibility check succeeds, but it is turned off for the javalib, so I compared the public and protected
signatures of the compiled classes (Scala 2.13) by hand: nothing is gone, and `equals`,
`remove(key, value)` and `replace(key, oldValue, newValue)` are new overrides.

## Changes after review (2026-12-24)

A reviewer who wrote no code checked the change. A second implementer session with a fresh context made the
changes below. It read the task folder, the skill's rules and this repository, checked each finding first, and
followed the same limits (no public session link).

In the class:

- `keySet().remove` and `entrySet().remove` call `remove(key)` of the map, which a subclass may override, as on
  `main`. The key set's method is the one from `main`. On JDK 21 the key set does this too, but the entry set
  doesn't. It was restored for both, because that is what subclasses get on `main`. `remove(key, value)` of the
  map still doesn't call `remove(key)`; `main` does that, JDK 21 doesn't.
- `equals` returns `true` at once for the map itself.
- `containsValue` doesn't use the overridable `values()` any more.
- Comments: `bucketFor` no longer claims that every evenly spaced sequence is spread evenly, and the one on
  `modCount` mentions `clear()`. The file names `ju.Iterator` in one way.

In the tests:

- `replaceAllDetectsChangedMappings` failed in 5 of 8 runs on JDK 21. When the callback removes the current key,
  `replaceAll` of JDK 21 sometimes stores the value under another key before it throws: in 3 % of 100000 maps
  with 2 mappings and in 8 % with 5. It always threw. The exception is still expected everywhere, the check of the
  values only off the JVM. After the change, 12 of 12 runs passed.
- The tests of the conditional `remove` and `replace` are skipped before JDK 20. According to the review, the
  release notes of JDK 20 (JDK-8178355) say that earlier releases compared the values with `equals`. The second
  session couldn't open the bug report and had only JDK 21, so this wasn't checked again.
- New: `viewsRemoveThroughTheRemoveMethodOfTheMap`, `bulkRemovalUsesTheEqualityOfASmallerArgument`,
  `clearRemovesEveryMapping` and `insertionsAllocateLittle`. The last one allows 100 bytes per mapping; 10000
  mappings take 58 on Scala Native and 26 on JDK 21. Each was seen to fail on a class with the matching mistake:
  removal that bypasses `remove(key)`, no `removeAll` in the views, a `clear()` that empties half of the table, and
  a table with four times as many buckets.

In this log: the statement on `hasNext()` after `clear()`, the description of the hash, and the numbers for D9.

Runs after the changes: `IdentityHashMapTest`, `MapFailFastTest`, `CollectionsTest` and `HashMapTest` on Scala
Native with Scala 3, 2.13 and 2.12, none failed; the map, set and `Collections` tests on JDK 21, 12 times, none
failed. The speed was not measured again.

## Contamination notes

- I remember from general knowledge that OpenJDK's `IdentityHashMap` uses open addressing with keys and values
  next to each other in one array, and moves later mappings into the gap when one is removed. That is a
  form of design B. I listed B because it is the other obvious answer to "where do keys and values live",
  judged it against the requirements only, and did not choose it.

## Declaration

I did not view or copy OpenJDK or other GPL-licensed implementation code while working on this change.
I did not open pull request 5805, its diff or comments, the branch `perf/identity-hashmap-open-addressing`,
or the Java SE API page of `IdentityHashMap`. The implementer is an AI model, so I can't rule out that its
training data contained such code; the contamination notes say what I recognised.

The second implementer session declares the same for its changes. It is an AI model too, and it recognised no
upstream solution in what it wrote.

## Follow-up review fixes (2026-12-25)

A follow-up clean-room review on PR #5805 checked subclass cloning, `putAll` resizing, `tableSizeFor` bounds, and
allocation-test stability without consulting any external implementation source:

- `clone()` now delegates to `super.clone()` and copies each bucket chain directly, preserving runtime subclass types
  and avoiding redundant rehashing or `put` calls.
- `putAll` pre-grows `table` once on the first new key (keeping non-structural value replacements from rehashing an
  active iterator's table).
- `tableSizeFor` short-circuits `expectedSize >= MaxTableSize` directly without relying on signed `Int` wraparound.
- `IdentityHashMapTest.allocatedBytes` drains pending weak-reference cleanup and adds `@annotation.nowarn` on
  `Thread.getId()`, plus tests for subclass `clone()` and `putAll`.
