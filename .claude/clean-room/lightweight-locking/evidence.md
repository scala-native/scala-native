# Evidence (this repository only)

- `runtime/monitor/package.scala`: 64-bit lock word = 56-bit owner `Thread` address, contended bit,
  6 recursion bits, type bit; inflated = 63-bit `ObjectMonitor` reference + type bit.
- `BasicMonitor.scala`: owner identified by comparing the header with the current thread's address;
  a waiter sets the contended bit and polls; the owner inflates on exit; monitors never deflate.
- `gc/immix/Marker.c`, `gc/commix/Marker.c` (`Marker_markLockWords`): markers follow the monitor
  pointer in the lock word of each object and of its class.
- `staticRoots.c`: lock words of static objects (classes, string literals) with an inflated monitor
  are registered through a root provider, because nothing else reaches those monitors.
- Boehm scans objects conservatively and finds the tagged monitor pointer as an interior pointer.
- `nativeThreadTLS.c`: TLS holds `currentThread` (the virtual thread while one is mounted) and
  `currentNativeThread` (always the carrier); `externalThreads.c` reassigns both from C.
- `VirtualThread.mount/unmount` switch `currentThread` through `NativeThread.setCurrentThread`.
- nativelib compiles against the JDK API, so it cannot read fields of javalib's `Thread`.
- `WeakReference` works on Immix/Commix (referent cleared during the collection) and on Boehm
  (disappearing link on a heap referent).

## Unknowns

- Whether a Boehm disappearing link tolerates a referent outside the GC heap. Avoided by design.
