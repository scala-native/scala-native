#ifndef IMMIX_COMMON_CONSTANTS_H
#define IMMIX_COMMON_CONSTANTS_H

#include <stddef.h>
#include <stdint.h>

#define WORD_SIZE (sizeof(word_t))

#define ALLOCATION_ALIGNMENT_WORDS 2
#define ALLOCATION_ALIGNMENT (ALLOCATION_ALIGNMENT_WORDS * WORD_SIZE)
#define ALLOCATION_ALIGNMENT_INVERSE_MASK (~((word_t)ALLOCATION_ALIGNMENT - 1))
// The largest size that rounding to ALLOCATION_ALIGNMENT keeps
#define MAX_ALLOCATION_SIZE                                                    \
    ((size_t)(SIZE_MAX & ALLOCATION_ALIGNMENT_INVERSE_MASK))

#define BLOCK_SIZE_BITS 15
#define LINE_SIZE_BITS 8
#define BLOCK_COUNT_BITS 24

// Most free blocks an allocator takes from the BlockAllocator at once
#ifndef BLOCK_BATCH_MAX
#define BLOCK_BATCH_MAX 16
#endif
#if BLOCK_BATCH_MAX < 1
#error "BLOCK_BATCH_MAX must be at least 1"
#endif

// size_t, as a number of blocks times this does not fit in 32 bits
#define BLOCK_TOTAL_SIZE ((size_t)1 << BLOCK_SIZE_BITS)
#define LINE_SIZE (1ULL << LINE_SIZE_BITS)
#define LINE_METADATA_SIZE 1
#define MAX_BLOCK_COUNT (1 << BLOCK_COUNT_BITS)

#define LINE_COUNT (BLOCK_TOTAL_SIZE / LINE_SIZE)

#define WORDS_IN_LINE (LINE_SIZE / WORD_SIZE)
#define WORDS_IN_BLOCK (BLOCK_TOTAL_SIZE / WORD_SIZE)

#define BLOCK_SIZE_IN_BYTES_MASK (BLOCK_TOTAL_SIZE - 1)
#define BLOCK_SIZE_IN_BYTES_INVERSE_MASK (~BLOCK_SIZE_IN_BYTES_MASK)

#define LARGE_BLOCK_SIZE_BITS 13
#define LARGE_BLOCK_SIZE (1 << LARGE_BLOCK_SIZE_BITS)

#define LARGE_OBJECT_MIN_SIZE_BITS 13

#define MIN_BLOCK_SIZE (1UL << LARGE_OBJECT_MIN_SIZE_BITS)

#define LARGE_BLOCK_MASK (~((1 << LARGE_OBJECT_MIN_SIZE_BITS) - 1))

#define EARLY_GROWTH_THRESHOLD (128 * 1024 * 1024UL)
#define EARLY_GROWTH_RATE 2.0
#define GROWTH_RATE 1.414213562

#endif // IMMIX_COMMON_CONSTANTS_H