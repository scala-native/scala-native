# Problem specification

Behaviour only. "Same object" always means reference equality (`eq`). Each requirement says whether
the current code already meets it.

## General contract

Paraphrased from the public Java SE 21 API documentation of `java.util.IdentityHashMap`, `Map` and
`Map.Entry`, without the implementation note.

- Two keys are the same key only if they are the same object. The same holds for values wherever
  values are compared.
- The `null` key and `null` values are allowed. A `null` key is one key like any other.
- No iteration order is promised, and the order may change when the map changes.
- `get`, `put`, `containsKey` and `remove` take constant time on average if identity hashes spread
  well.
- The constructor's expected size is a hint. It may affect speed and memory, never results. A
  negative hint throws `IllegalArgumentException`. The no-argument constructor may start with any size.
- `IdentityHashMap(Map)` copies all mappings and throws `NullPointerException` for `null`. So does
  `putAll`.
- `get` and `remove(key)` return the value, or `null` if there is no mapping. `put` returns the
  previous value, or `null`.
- `clone()` returns an independent map with the same mappings. Keys and values are not copied.
- `size`, `isEmpty`, `clear` as in `Map`.
- `keySet`, `values` and `entrySet` are live views. They support removal through the iterator,
  `remove`, `removeAll`, `retainAll` and `clear`. They don't support `add` or `addAll`.
- `keySet().contains`, `remove` and `containsAll` compare by reference. Its `hashCode` is the sum of
  the identity hash codes of the keys. It equals another set only if that set holds exactly the same
  objects.
- `values().contains`, `remove` and `containsAll` compare by reference.
- An entry equals another `Map.Entry` if keys are the same object and values are the same object. Its
  `hashCode` is `identityHashCode(key) ^ identityHashCode(value)`. Entry set membership follows from
  that.
- The map's `hashCode` is the sum of its entries' hash codes.
- Iterators of all views are fail-fast on a best-effort basis: after a mapping was added or removed
  other than through the iterator itself, the iterator throws `ConcurrentModificationException`.
  Replacing the value of an existing key is not such a change.
- The class is not thread-safe.

Our own additional rules, met by `main` and covered by our tests:

- `removeAll` and `retainAll` on the views ask the argument whether it contains each element, so
  the argument's own equality decides. A `null` argument throws even if the map is empty. The argument
  may be the view itself.
- `forEach` on each view throws `ConcurrentModificationException` right after a callback that added
  or removed a mapping, also when it was the only or the last callback.

## D1: every operation allocates

**Required behaviour:** looking up, removing, or replacing a mapping allocates nothing on the heap.
Inserting allocates no more per mapping than needed for the design, and less than `main`.

**Current behaviour:** `get`, `containsKey`, `put` and `remove` each create an `IdentityBox`.

**Fix requirements:** keep the memory per mapping and the cost of an empty or tiny map in mind. Small,
short-lived maps are the motivating case. Memory for the backing storage must be proportional to the
number of mappings the map was sized for or has held; don't reserve several times what is needed. A
removed mapping's key and value must become collectable: neither the map nor a finished operation may
keep them alive.

## D2: `equals` (fails on main)

**Required behaviour:** this map equals another map exactly when `this.entrySet()` equals
`m.entrySet()`, so keys and values are compared by reference as long as `this` is an identity map.
Between two identity maps `equals` is symmetric and transitive, and equal maps have equal hash codes.
Against another kind of map symmetry is not promised by the documentation.

**Current behaviour:** the inherited comparison uses `Objects.equals` on values and asks the other
map to find the key.

**Open point:** a maintainer suggested to compare by reference only if the other map is an
`IdentityHashMap` and to keep the inherited comparison otherwise, expecting that to match the JDK. The
black-box results in `evidence.md` show that a JVM returns `false` for an equal but different value
object in a `HashMap`. Implement the documented behaviour, and keep the decision in one place so that
it can be changed in one line. The shared tests assert what a JVM does.

**Fix requirements:** another map may reject a key type or `null` by throwing `ClassCastException` or
`NullPointerException`; that means "not equal", as in `AbstractMap.equals` on `main`.

## D3: conditional `remove` and `replace` (fails on main)

**Required behaviour:** `remove(key, value)` removes the mapping only if it exists and maps to the same
object as `value`. `replace(key, oldValue, newValue)` replaces only under the same condition. Both
return whether they changed the map. A mapping to `null` matches `null`; a missing mapping doesn't
match `null`.

**Current behaviour:** the inherited methods accept an equal but different value object.

## D4: entries stay valid

**Required behaviour:** an entry obtained from an entry set iterator or from `forEach` stays usable for as
long as its mapping exists, whatever else happens to the map: other mappings removed through the same
iterator, through another view or through the map, other mappings added, or the storage growing.
`getKey` returns the key, `getValue` returns the current value, and `setValue` changes the map's value
and returns the previous one.

**Current behaviour:** met by `main`. A new design must not lose it.

**After the mapping was removed**, the Java documentation leaves an entry's behaviour undefined. Keep what
`main` does for `getKey` and `getValue`: they return the last key and value and don't throw.
`setValue` on such an entry must not change the map, and in particular must not write into another
mapping. If the same key was added again later, the old entry must not write into the new mapping
unless you can show that this is what `main` does.

## D5: `toString`, `equals` and `hashCode` of an entry never throw because it was removed

**Required behaviour:** `val e = it.next(); it.remove(); println(e)` prints something useful. While the
mapping exists, `toString` is `key=value`.

**Current behaviour:** met by `main`.

## D6: modification checks after callbacks

**Required behaviour:** see "Our own additional rules". It covers `forEach` of all three views and of the map.
A callback that only replaces the value of an existing key is allowed, and the traversal goes on.

**Current behaviour:** met by `main`.

## D7: `replaceAll`

**Required behaviour:** replaces each value with the function's result. If the function adds or removes a
mapping, `replaceAll` throws `ConcurrentModificationException`, and no mapping has received a value that was
computed for another key. If the function throws, the exception reaches the caller and the map stays
usable.

**Current behaviour:** met by `main`.

## D8: running out of memory

**Required behaviour:** if an allocation inside the class throws `OutOfMemoryError`, every mapping that is
still in the map can be found by `get`, `size` agrees with what an iterator returns, and later
operations work. Removing should not need to allocate at all.

**Current behaviour:** met by `main`.

## D9: regularly spaced identity hashes

**Required behaviour:** keys whose identity hashes differ by a constant power-of-two step (objects of one
class allocated in a row, or elements of a preallocated pool) must not degrade lookups, insertion or
removal noticeably compared with well spread hashes. That holds for present keys and for missing keys.

**Current behaviour:** met by `main`.

**Fix requirements:** measure it; don't argue it. A test with a time limit is not wanted in the test suite,
a note in `provenance-log.md` with the numbers is.
