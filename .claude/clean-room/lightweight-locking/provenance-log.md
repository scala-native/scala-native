# Provenance log

Implementer session link: (filled in at the end)
Task pack commit: (the commit adding this folder)

| When | Source (URL / path / CVS revision) | Allowed category | Used for |
|---|---|---|---|
| 2026-11-16 | Task brief paraphrasing JEP 450 "Locking" | JEP prose | Goal: tag bits, per-thread list, table |
| 2026-11-16 | This repository (`runtime/monitor`, GC sources, `NativeThread`, `VirtualThread`) | ours | Everything else |

## Design notes

See `design.md`.

## Contamination notes

I know from public prose that HotSpot keeps a per-thread "lock stack" and a monitor table with a
per-thread cache; that is the extent of it and it is also what the task brief states. No HotSpot
code was viewed or recalled. Data structures, protocols, capacities and GC integration here were
designed from our existing thin-lock code.

## Declaration

I did not view or copy OpenJDK or other GPL-licensed implementation code while working on this change.
