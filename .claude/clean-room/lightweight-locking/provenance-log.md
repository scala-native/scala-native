# Provenance log

Implementer session link: claude://claude.ai/epitaxy/local_31aad2c5-b062-4250-a354-fa93dae2f476
Task pack commit: 684175a51 (design: bd6f721c0, implementation: 98bbd1af8)

| When | Source (URL / path / CVS revision) | Allowed category | Used for |
|---|---|---|---|
| 2026-11-16 | Task brief paraphrasing JEP 450 "Locking" | JEP prose | Goal: tag bits, per-thread list, table |
| 2026-11-16 | This repository (`runtime/monitor`, GC sources, `NativeThread`, `VirtualThread`) | ours | Everything else |
| 2026-11-25 | Disassembly and `sample` profiles of our own `MonitorBench` binaries | ours | Fast-path tuning (read before CAS, inline recursion, inline cache probe) |

Review: a subagent of this session ran the `code-review` (CodeRabbit, which uploads the diff) and
`simplify` skills on the uncommitted change under the same clean-room rules.

## Design notes

See `design.md`.

Deflation (2026-12-14): derived from the invariants of this implementation (acquisition is a CAS
of the owner field from null; waiters hold the monitor reference across `wait`; lookups are
lock-free). No external source was consulted.

## Contamination notes

I know from public prose that HotSpot keeps a per-thread "lock stack" and a monitor table with a
per-thread cache; that is the extent of it and it is also what the task brief states. No HotSpot
code was viewed or recalled. Data structures, protocols, capacities and GC integration here were
designed from our existing thin-lock code.

## Declaration

I did not view or copy OpenJDK or other GPL-licensed implementation code while working on this change.
