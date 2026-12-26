#if defined(SCALANATIVE_GC_IMMIX) || defined(SCALANATIVE_GC_COMMIX)

#include "shared/MemoryPools.h"
#include "immix_commix/MemoryPools.h"
#include "immix_commix/CollectorState.h"
#include "immix_commix/MutatorThread.h"
#include "immix_commix/metadata/BlockMeta.h"
#include <string.h>

enum { SmallObjectSpace = 0, LargeObjectSpace = 1 };

atomic_uint_least64_t MemoryPools_liveSmallLines = 0;
atomic_uint_least64_t MemoryPools_liveLargeBytes = 0;
atomic_uint_least64_t MemoryPools_largeAllocatedBytes = 0;

// Heap state at the last collection, double-buffered for readers. A
// collection writes the slot of the next sequence number, then publishes it.
typedef struct {
    uint64_t live[MEMORY_POOLS_MAX];
    uint64_t allocated[MEMORY_POOLS_MAX];
} Snapshot;
static Snapshot snapshots[2];
static atomic_uint_least64_t published = 0;
static uint64_t startAllocated[MEMORY_POOLS_MAX];

int MemoryPools_count(void) { return 2; }

const char *MemoryPools_name(int pool) {
    return pool == SmallObjectSpace ? "Small Object Space"
                                    : "Large Object Space";
}

// Allocated bytes of each pool, with the list lock held or the world stopped.
// Approximate while threads allocate: the total is read first, so a large
// object allocated in between is not counted in the small object space.
static void allocatedBytes(uint64_t *allocated) {
    uint64_t total = MutatorThreads_allocatedBytes();
    uint64_t large = atomic_load_explicit(&MemoryPools_largeAllocatedBytes,
                                          memory_order_relaxed);
    allocated[SmallObjectSpace] = total > large ? total - large : 0;
    allocated[LargeObjectSpace] = large;
}

void MemoryPools_startCollection(void) {
    allocatedBytes(startAllocated);
    atomic_store_explicit(&MemoryPools_liveSmallLines, 0, memory_order_relaxed);
    atomic_store_explicit(&MemoryPools_liveLargeBytes, 0, memory_order_relaxed);
}

void MemoryPools_endCollection(void) {
    uint64_t next = atomic_load_explicit(&published, memory_order_relaxed) + 1;
    Snapshot *s = &snapshots[next & 1];
    s->live[SmallObjectSpace] =
        atomic_load_explicit(&MemoryPools_liveSmallLines,
                             memory_order_relaxed) *
        LINE_SIZE;
    s->live[LargeObjectSpace] =
        atomic_load_explicit(&MemoryPools_liveLargeBytes, memory_order_relaxed);
    memcpy(s->allocated, startAllocated, sizeof startAllocated);
    atomic_store_explicit(&published, next, memory_order_release);
}

// Committed is counted in blocks: free blocks belong to the small object
// space, which takes them first. Approximate unless the world is stopped.
static void committedBytes(PoolUsage *usage) {
    uint64_t smallBlocks = 0, largeBlocks = 0, freeBlocks = 0;
    BlockMeta *blocks = (BlockMeta *)heap.blockMetaStart;
    uint32_t count = (uint32_t)((BlockMeta *)__atomic_load_n(&heap.blockMetaEnd,
                                                             __ATOMIC_ACQUIRE) -
                                blocks);
    for (uint32_t i = 0; i < count;) {
        BlockMeta *block = &blocks[i];
        uint8_t flags =
            __atomic_load_n(&block->block.simple.flags, __ATOMIC_RELAXED);
        uint32_t size = 1;
        switch (flags) {
        case block_simple:
        case block_marked:
            smallBlocks++;
            break;
        case block_superblock_start:
        case block_superblock_start_me:
            size = BlockMeta_SuperblockSize(block);
            if (size == 0 || size > count - i)
                size = 1;
            largeBlocks += size;
            break;
        case block_superblock_middle:
            largeBlocks++;
            break;
        case block_free:
        case block_coalesce_me:
            freeBlocks++;
            break;
        default: // reserved for the collector, or released
            break;
        }
        i += size;
    }
    usage[SmallObjectSpace].committed =
        (smallBlocks + freeBlocks) * BLOCK_TOTAL_SIZE;
    usage[LargeObjectSpace].committed = largeBlocks * BLOCK_TOTAL_SIZE;
}

// Copies the last snapshot, again if a collection reused its slot meanwhile
static void lastCollection(Snapshot *copy) {
    uint64_t seq;
    do {
        seq = atomic_load_explicit(&published, memory_order_acquire);
        *copy = snapshots[seq & 1];
        atomic_thread_fence(memory_order_acquire);
    } while (atomic_load_explicit(&published, memory_order_relaxed) - seq > 1);
}

void MemoryPools_collectionUsage(PoolUsage *usage) {
    Snapshot s;
    lastCollection(&s);
    for (int i = 0; i < MEMORY_POOLS_MAX; i++)
        usage[i].used = s.live[i];
    committedBytes(usage);
}

void MemoryPools_measure(PoolUsage *usage, bool lock) {
    uint64_t allocated[MEMORY_POOLS_MAX];
    if (lock)
        MutatorThreads_lockRead();
    allocatedBytes(allocated);
    if (lock)
        MutatorThreads_unlockRead();
    Snapshot s;
    lastCollection(&s);
    for (int i = 0; i < MEMORY_POOLS_MAX; i++) {
        uint64_t since =
            allocated[i] > s.allocated[i] ? allocated[i] - s.allocated[i] : 0;
        usage[i].used = s.live[i] + since;
    }
    committedBytes(usage);
}

#endif
