#ifndef SCALANATIVE_NATIVE_MEMORY_H
#define SCALANATIVE_NATIVE_MEMORY_H

#include <stdbool.h>
#include <stdint.h>

// Memory of zones, from both the Scala and the C (safe zone) allocators:
// open zones, bytes claimed by them, and bytes their pools hold.
void scalanative_zone_stats_add(int64_t zones, int64_t claimed,
                                int64_t reserved);
// Writes the count, claimed and reserved bytes
void scalanative_zone_stats(int64_t *stats);

// Bytes in use and held by the C allocator (malloc); false if unknown
bool scalanative_native_heap_usage(int64_t *used, int64_t *committed);

#endif // SCALANATIVE_NATIVE_MEMORY_H
