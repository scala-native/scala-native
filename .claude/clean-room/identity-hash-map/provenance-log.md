# Provenance log

Implementer session link: not available to the implementer; the session that started it has to add it
Task pack commit: f959e18

Guard: the skill was not in the implementer session's list of skills, so its hook was not active. The
instructions were followed by hand, as the README allows. Run by hand on the example command, the guard
script refuses it (exit code 2).

| When | Source (URL / path / revision) | Allowed category | Used for |
|---|---|---|---|
| | | | |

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

<Initial size, growth, hashing, removal, iteration, entries, fail-fast checks: what you chose and why, in
your own words, with measurements where they decided it.>

## Contamination notes

- I remember from general knowledge that OpenJDK's `IdentityHashMap` uses open addressing with keys and values
  next to each other in one array, and moves later mappings into the gap when one is removed. That is a
  form of design B. I listed B because it is the other obvious answer to "where do keys and values live",
  judged it against the requirements only, and did not choose it.

## Declaration

<Written by the implementer when the work is done.>
