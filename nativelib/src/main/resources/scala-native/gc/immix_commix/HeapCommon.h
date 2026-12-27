#ifndef IMMIX_COMMIX_HEAP_COMMON_H
#define IMMIX_COMMIX_HEAP_COMMON_H

// The heap functions that Immix and Commix share (HeapCommon.c), for the Heap
// struct of the collector that includes this header, right after the struct
// (Heap.h in either directory)

#include <string.h>
#include "immix_commix/metadata/BlockMeta.h"

static inline bool Heap_IsWordInHeap(Heap *heap, word_t *word) {
    return word >= heap->heapStart && word < heap->heapEnd;
}

static inline LineMeta *Heap_LineMetaForWord(Heap *heap, word_t *word) {
    // assumes there are no gaps between lines
    assert(LINE_COUNT * LINE_SIZE == BLOCK_TOTAL_SIZE);
    assert(Heap_IsWordInHeap(heap, word));
    word_t lineGlobalIndex =
        ((word_t)word - (word_t)heap->heapStart) >> LINE_SIZE_BITS;
    assert(lineGlobalIndex >= 0);
    LineMeta *lineMeta = (LineMeta *)heap->lineMetaStart + lineGlobalIndex;
    assert(lineMeta < (LineMeta *)heap->lineMetaEnd);
    return lineMeta;
}

static inline uint32_t Heap_blockRange(Heap *heap) {
    return (uint32_t)((BlockMeta *)heap->blockMetaEnd -
                      (BlockMeta *)heap->blockMetaStart);
}

// Whether the memory of a block just taken for allocation is still zero.
// From now on it is not.
static inline bool Heap_takeZeroedBlock(Heap *heap, BlockMeta *block) {
    ubyte_t *dirty =
        &heap->blockDirty[BlockMeta_GetBlockIndex(heap->blockMetaStart, block)];
    bool zeroed = *dirty == 0;
    *dirty = 1;
    return zeroed;
}

static inline void Heap_markBlocksDirty(Heap *heap, BlockMeta *first,
                                        uint32_t count) {
    memset(
        &heap->blockDirty[BlockMeta_GetBlockIndex(heap->blockMetaStart, first)],
        1, count);
}

bool Heap_isGrowingPossible(Heap *heap, uint32_t incrementInBlocks);
uint32_t Heap_ReleasableBlocks(Heap *heap, uint32_t freeBlocks,
                               bool explicitCollection);
uint32_t Heap_MinReleasedBlocks(void);
bool Heap_AlignToPages(Heap *heap, BlockMeta **first, uint32_t *count);
bool Heap_ReleaseBlocks(Heap *heap, BlockMeta *first, uint32_t count);
bool Heap_AddBlocks(Heap *heap, uint32_t count, bool contiguous, bool reuse);
void Heap_Regrow(Heap *heap);
void Heap_TrimReleasedTail(Heap *heap);
void Heap_RefillEmergencyBlock(Heap *heap);
void Heap_ThrowOutOfMemory(Heap *heap);
void Heap_exitWithOutOfMemory(const char *details);
size_t Heap_getMemoryLimit();
size_t Heap_getMemoryUsed(Heap *heap);
word_t *Heap_mapAndAlign(size_t memoryLimit, size_t alignmentSize);
size_t Heap_limitMaxHeapSize(size_t maxHeapSize);
size_t Heap_bytemapCoverage(size_t maxHeapSize);
word_t *Heap_mapHeapSpace(size_t maxHeapSize);

#endif // IMMIX_COMMIX_HEAP_COMMON_H
