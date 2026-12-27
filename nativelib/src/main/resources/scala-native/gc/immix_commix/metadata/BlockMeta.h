#ifndef IMMIX_COMMIX_BLOCKMETA_H
#define IMMIX_COMMIX_BLOCKMETA_H

#define LAST_HOLE -1

#include <assert.h>
#include <stdint.h>
#include <string.h>
#include "immix_commix/metadata/LineMeta.h"
#include "shared/GCTypes.h"
#include "immix_commix/CommonConstants.h"
#include "immix_commix/UInt24.h"

typedef enum {
    block_free = 0x0,
    block_simple = 0x1,
    block_superblock_start = 0x2,
    block_superblock_middle = 0x3,
    block_reserved = 0x4,
    block_marked = 0x5,              // 0x4 | block_simple
    block_superblock_start_me = 0xb, // block_superblock_middle | 0x8
    block_coalesce_me = 0x13,        // block_superblock_middle | 0x10
    // Free, its memory given back to the OS. Not swept or allocated from until
    // the heap grows into it again.
    block_released = 0x20
} BlockFlag;

typedef struct {
    union {
        struct {
            uint8_t flags;
            int8_t first;
            // Sticky Immix: whether the allocator took the block, or a hole
            // in it, since the block was last swept.
            uint8_t touched;
            // Sticky Immix: free lines the last sweep left in the block.
            uint8_t freeLines;
        } simple;
        // UInt24 type is used for cross-platform compat, due to Windows
        // problems with aligment of bitfields. See commix/GreyPackets.h
        struct {
            uint8_t flags;
            UInt24 size;
        } superblock;
    } block;
#if defined(SCALANATIVE_GC_COMMIX) && defined(GC_ASSERTIONS)
    int32_t nextBlock : BLOCK_COUNT_BITS;
    uint8_t debugFlag; // only for debugging
#else
    int32_t nextBlock;
#endif
} BlockMeta;

#define sizeof_field(s, m) (sizeof((((s *)0)->m)))
static_assert(sizeof_field(BlockMeta, block) == sizeof(uint32_t),
              "BlockMeta block should have size of uint32");

#ifdef GC_ASSERTIONS
typedef enum {
    dbg_must_sweep = 0x0,

    dbg_free = 0x1,
    dbg_partial_free = 0x2,
    dbg_not_free = 0x3,

    dbg_free_in_collection = 0x4,

    dbg_in_use = 0x5
} DebugFlag;
#endif

static_assert(LINE_COUNT <= UINT8_MAX, "free lines of a block fit in a byte");

static inline bool BlockMeta_IsFree(BlockMeta *blockMeta) {
    return blockMeta->block.simple.flags == block_free;
}
static inline bool BlockMeta_IsSimpleBlock(BlockMeta *blockMeta) {
    uint8_t flags = blockMeta->block.simple.flags;
    return flags == block_simple || flags == block_marked;
}
static inline bool BlockMeta_IsReleased(BlockMeta *blockMeta) {
    return blockMeta->block.simple.flags == block_released;
}
static inline bool BlockMeta_IsReserved(BlockMeta *blockMeta) {
    return blockMeta->block.simple.flags == block_reserved;
}
static inline bool BlockMeta_IsSuperblockStart(BlockMeta *blockMeta) {
    return blockMeta->block.simple.flags == block_superblock_start;
}
static inline bool BlockMeta_IsSuperblockMiddle(BlockMeta *blockMeta) {
    return blockMeta->block.simple.flags == block_superblock_middle;
}
static inline bool BlockMeta_IsCoalesceMe(BlockMeta *blockMeta) {
    return blockMeta->block.simple.flags == block_coalesce_me;
}
static inline bool BlockMeta_IsSuperblockStartMe(BlockMeta *blockMeta) {
    return blockMeta->block.simple.flags == block_superblock_start_me;
}

static inline uint32_t BlockMeta_SuperblockSize(BlockMeta *blockMeta) {
    return UInt24_toUInt32(blockMeta->block.superblock.size);
}

static inline bool BlockMeta_ContainsLargeObjects(BlockMeta *blockMeta) {
    return BlockMeta_IsSuperblockStart(blockMeta) ||
           BlockMeta_IsSuperblockMiddle(blockMeta);
}

static inline void BlockMeta_SetSuperblockSize(BlockMeta *blockMeta,
                                               int32_t superblockSize) {
    assert(!BlockMeta_IsSuperblockStart(blockMeta) || superblockSize > 0);
    assert(!BlockMeta_IsSimpleBlock(blockMeta));

    blockMeta->block.superblock.size = UInt24_fromUInt32(superblockSize);
}

static inline void BlockMeta_SetFlagAndSuperblockSize(BlockMeta *blockMeta,
                                                      BlockFlag blockFlag,
                                                      int32_t superblockSize) {
    assert(blockFlag != block_superblock_start || superblockSize > 0);
    assert(blockFlag != block_coalesce_me || superblockSize > 0);
    assert(blockFlag != block_simple);
    struct {
        uint8_t flags;
        UInt24 size;
    } combined;
    combined.flags = blockFlag;
    combined.size = UInt24_fromUInt32(superblockSize);

    *((int32_t *)&blockMeta->block.superblock) = *((int32_t *)&combined);
}

static inline void BlockMeta_SetFirstFreeLine(BlockMeta *blockMeta,
                                              int8_t freeLine) {
    assert(BlockMeta_IsSimpleBlock(blockMeta));
    assert(freeLine == LAST_HOLE || (freeLine >= 0 && freeLine < LINE_COUNT));
    blockMeta->block.simple.first = freeLine;
}

static inline void BlockMeta_SetTouched(BlockMeta *blockMeta, bool touched) {
    blockMeta->block.simple.touched = touched;
}

static inline bool BlockMeta_IsTouched(BlockMeta *blockMeta) {
    return blockMeta->block.simple.touched;
}

static inline uint8_t BlockMeta_FreeLines(BlockMeta *blockMeta) {
    return blockMeta->block.simple.freeLines;
}

static inline void BlockMeta_SetFreeLines(BlockMeta *blockMeta,
                                          uint8_t freeLines) {
    blockMeta->block.simple.freeLines = freeLines;
}

static inline int8_t BlockMeta_FirstFreeLine(BlockMeta *blockMeta) {
    assert(BlockMeta_IsSimpleBlock(blockMeta));

    return blockMeta->block.simple.first;
}

static inline void BlockMeta_SetFlag(BlockMeta *blockMeta,
                                     BlockFlag blockFlag) {
    blockMeta->block.simple.flags = blockFlag;
}

static inline void BlockMeta_Clear(BlockMeta *blockMeta) {
    memset(blockMeta, 0, sizeof(BlockMeta));
}

static inline bool BlockMeta_IsMarked(BlockMeta *blockMeta) {
    return blockMeta->block.simple.flags == block_marked;
}

static inline void BlockMeta_Unmark(BlockMeta *blockMeta) {
    blockMeta->block.simple.flags = block_simple;
}

static inline void BlockMeta_Mark(BlockMeta *blockMeta) {
    blockMeta->block.simple.flags = block_marked;
}

// Block specific

static inline word_t *Block_GetLineAddress(word_t *blockStart, int lineIndex) {
    assert(lineIndex >= 0);
    assert(lineIndex < LINE_COUNT);
    return blockStart + (WORDS_IN_LINE * lineIndex);
}

static inline word_t *Block_GetBlockEnd(word_t *blockStart) {
    return blockStart + (WORDS_IN_LINE * LINE_COUNT);
}

static inline uint32_t Block_GetLineIndexFromWord(word_t *blockStart,
                                                  word_t *word) {
    return (uint32_t)((word_t)word - (word_t)blockStart) >> LINE_SIZE_BITS;
}

static inline word_t *Block_GetLineWord(word_t *blockStart, int lineIndex,
                                        int wordIndex) {
    assert(wordIndex < WORDS_IN_LINE);
    return &Block_GetLineAddress(blockStart, lineIndex)[wordIndex];
}

static inline word_t *Block_GetBlockStartForWord(word_t *word) {
    return (word_t *)((word_t)word & BLOCK_SIZE_IN_BYTES_INVERSE_MASK);
}

// A block of a superblock after its first one; the size field holds the
// distance to the first one.
static inline void BlockMeta_SetSuperblockMiddle(BlockMeta *blockMeta,
                                                 BlockMeta *superblockStart) {
    assert(blockMeta > superblockStart);
    BlockMeta_SetFlagAndSuperblockSize(blockMeta, block_superblock_middle,
                                       (int32_t)(blockMeta - superblockStart));
}

static inline BlockMeta *BlockMeta_GetSuperblockStart(word_t *blockMetaStart,
                                                      BlockMeta *blockMeta) {
    BlockMeta *current = blockMeta;
    if (BlockMeta_IsSuperblockMiddle(current)) {
        current -= BlockMeta_SuperblockSize(current);
        assert((word_t *)current >= blockMetaStart);
    }
    assert(BlockMeta_IsSuperblockStart(current));
    return current;
}

// Transitional Block<->BlockMeta
static inline uint32_t BlockMeta_GetBlockIndex(word_t *blockMetaStart,
                                               BlockMeta *blockMeta) {
    return blockMeta - (BlockMeta *)blockMetaStart;
}

static inline uint32_t Block_GetBlockIndexForWord(word_t *heapStart,
                                                  word_t *word) {
    word_t *blockStart = Block_GetBlockStartForWord(word);
    return (uint32_t)((blockStart - heapStart) / WORDS_IN_BLOCK);
}

static inline word_t *Block_GetStartFromIndex(word_t *heapStart,
                                              uint32_t index) {
    return heapStart + (WORDS_IN_BLOCK * index);
}

static inline word_t *BlockMeta_GetBlockStart(word_t *blockMetaStart,
                                              word_t *heapStart,
                                              BlockMeta *blockMeta) {
    uint32_t index = BlockMeta_GetBlockIndex(blockMetaStart, blockMeta);
    return Block_GetStartFromIndex(heapStart, index);
}

static inline BlockMeta *BlockMeta_GetFromIndex(word_t *blockMetaStart,
                                                uint32_t index) {
    return (BlockMeta *)blockMetaStart + index;
}

static inline BlockMeta *Block_GetBlockMeta(word_t *blockMetaStart,
                                            word_t *heapStart, word_t *word) {
    uint32_t index = Block_GetBlockIndexForWord(heapStart, word);
    return BlockMeta_GetFromIndex(blockMetaStart, index);
}

#endif // IMMIX_COMMIX_BLOCKMETA_H
