# Evidence

Everything here comes from our repository, issue 5760, or black-box runs of a small probe program on
a JVM (OpenJDK 21.0.13.1 binary, no sources). The probe only calls the public API and prints results.

## Why change the class at all

- On `main` the class delegates to `HashMap[IdentityBox[K], V]`. Every `get`, `containsKey`, `put`
  and `remove` allocates an `IdentityBox` first. Every inserted mapping keeps two objects alive (the
  box and the hash map's node) plus its share of the table.
- Issue 5760 reports a profile of a real program in which `IdentityHashMap` and `HashMap` operations
  take 5.7% of the CPU samples, with small and short-lived identity maps on a hot path.

## `System.identityHashCode` in Scala Native

`javalib/src/main/scala/java/lang/System.scala` computes it from the object's address. Objects are
aligned, so the lowest bits are always the same, and objects that were allocated one after another
have regularly spaced addresses. The hash is cheap to compute and needs no per-object storage.

## Behaviour of `main`

| Behaviour | `main` | Checked by |
|---|---|---|
| `equals` with a `HashMap` that maps the same key object to an equal but different value object | `true` (`AbstractMap.equals` goes through `Objects.equals`) | reading our code |
| `remove(key, value)` and `replace(key, old, new)` with an equal but different value object | act on the mapping (inherited from `Map`, `Objects.equals`) | reading our code |
| An entry that an iterator returned earlier, after `iterator.remove()` of another entry | still valid | reading our code |
| `toString` of an entry after it was removed through its iterator | prints `key=value` | reading our code |
| `forEach` on each view, when the only or last callback adds a mapping | throws `ConcurrentModificationException` | `MapFailFastTest.viewForEachDetectsChangeByLastCallback` |
| `removeAll` / `retainAll` on the views | match with the argument's own `contains` | `IdentityHashMapTest` |

## Black-box results on the JVM

`k` is one key object; `v1` and `v2` are two different `Integer` objects with the same value.

| Call | Result |
|---|---|
| identity map `{k=v1}` `.equals(` hash map `{k=v2}` `)` | `false` |
| hash map `{k=v2}` `.equals(` identity map `{k=v1}` `)` | `true` |
| identity map `{k=v1}` `.equals(` hash map `{k=v1}` `)`, both directions | `true` |
| identity map `{k=v1}` `.equals(` identity map `{k=v2}` `)` | `false` |
| `entrySet().equals` and `keySet().equals`, identity view against hash map view with an equal but different object | `false`; the reverse direction gives `true` |
| `remove(k, v2)` and `replace(k, v2, x)` on `{k=v1}` | `false`, map unchanged |
| entry removed through its iterator: `toString`, `hashCode`, `equals(itself)` | do not throw |
| `setValue` on an entry, after another key was added to the map | writes through to the map |
| `replaceAll` whose function removes the current key | `ConcurrentModificationException`, for 1, 2 and 5 mappings |
| `forEach` on the map whose callback adds a key | `ConcurrentModificationException` |
| `forEach` on the map whose callback replaces the value of an existing key | completes |
| `keySet().add` | `UnsupportedOperationException` |
| `iterator.remove()` twice, or before `next()` | `IllegalStateException` |
| `next()` at the end | `NoSuchElementException` |
| negative expected size | `IllegalArgumentException` |
| `null` map passed to the constructor | `NullPointerException` |

## Unknowns

- How much of the difference to a plain `HashMap` is the wrapper allocation and how much is the
  shape of the table. Measure before you tune.
