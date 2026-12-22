#ifndef IMMIX_COMMIX_ALLOCATION_FAST_PATH_H
#define IMMIX_COMMIX_ALLOCATION_FAST_PATH_H

// On 64-bit targets generated code allocates small objects and arrays like
// Allocator_Alloc and calls scalanative_GC_alloc_small/_array when they do not
// fit. It reads currentMutatorThread and relies on this layout, keep in sync
// with codegen.AllocationFastPath.

#include <stddef.h>
#include "immix_commix/CommonConstants.h"
#include "immix_commix/datastructures/Bytemap.h"

#if UINTPTR_MAX == UINT64_MAX
_Static_assert(offsetof(MutatorThread, allocator) == 0,
               "the mutator thread starts with its allocator");
_Static_assert(offsetof(Allocator, bytemap) == 0, "Allocator.bytemap");
_Static_assert(offsetof(Allocator, cursor) == 8, "Allocator.cursor");
_Static_assert(offsetof(Allocator, limit) == 16, "Allocator.limit");
_Static_assert(offsetof(Bytemap, firstAddress) == 0, "Bytemap.firstAddress");
_Static_assert(offsetof(Bytemap, data) == 24, "Bytemap.data");
_Static_assert(ALLOCATION_ALIGNMENT == 16, "one bytemap entry per 16 bytes");
_Static_assert(om_allocated == 2, "ObjectMeta of an allocated object");
_Static_assert(LARGE_BLOCK_SIZE == 8192, "the largest small object");
#endif

#endif // IMMIX_COMMIX_ALLOCATION_FAST_PATH_H
