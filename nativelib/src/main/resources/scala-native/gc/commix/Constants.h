#ifndef IMMIX_CONSTANTS_H
#define IMMIX_CONSTANTS_H

#include "immix_commix/Constants.h"

#define MAX_UNAVAILABLE_RATIO 0.25
#define MIN_FREE_RATIO_TO_DEFER_UNAVAILABLE_GROWTH 0.65
// Free heap below which a failed allocation at the size limit throws OOM.
#define OOM_MIN_FREE_PERCENT 2
// Collections in a row whose freed memory other mutators may take entirely
// before the collecting thread grows the heap by a block.
#define MAX_LOST_COLLECTIONS 3
// Below this share of free blocks after a collection, medium objects use holes
#define MEDIUM_HOLES_FREE_PERCENT 10

#define STATS_MEASUREMENTS 2000

#define GREY_PACKET_RATIO 0.01

#ifndef GREY_PACKET_SIZE
#define GREY_PACKET_SIZE (2 * 1024)
#endif

#define GREY_PACKET_ITEMS ((GREY_PACKET_SIZE / WORD_SIZE) - 2)

#ifndef ARRAY_SPLIT_THRESHOLD
#define ARRAY_SPLIT_THRESHOLD 512
#endif
#define ARRAY_SPLIT_BATCH ARRAY_SPLIT_THRESHOLD

#ifndef SWEEP_BATCH_SIZE
#define SWEEP_BATCH_SIZE 32
#endif

#ifndef LAZY_SWEEP_MIN_BATCH
#define LAZY_SWEEP_MIN_BATCH 16
#endif

#define MIN_SWEEP_BATCHES_PER_THREAD 3

#ifndef SWEEP_RESERVE_BLOCKS
#define SWEEP_RESERVE_BLOCKS 4
#endif

#ifndef MARK_MIN_PACKETS_PER_THREAD
#define MARK_MIN_PACKETS_PER_THREAD 3
#endif

// one for current thread other for mutator thread
#define MARK_SPAWN_THREADS_MIN_PACKETS (2 * MARK_MIN_PACKETS_PER_THREAD)

#ifndef MARK_MAX_WORK_PER_PACKET
#define MARK_MAX_WORK_PER_PACKET 512
#endif

#endif // IMMIX_CONSTANTS_H
