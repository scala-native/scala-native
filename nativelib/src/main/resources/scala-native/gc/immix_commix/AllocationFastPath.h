#ifndef IMMIX_COMMIX_ALLOCATION_FAST_PATH_H
#define IMMIX_COMMIX_ALLOCATION_FAST_PATH_H

// Generated code allocates small objects and arrays like Allocator_Alloc and
// calls scalanative_GC_alloc_small/_array when they do not fit. The build
// defines SCALANATIVE_INLINE_ALLOC and the layout the generated code relies
// on, see codegen.AllocationFastPath.

#ifdef SCALANATIVE_INLINE_ALLOC
#include <stddef.h>
#include "immix_commix/CommonConstants.h"
#include "immix_commix/datastructures/Bytemap.h"

#define CHECK_INLINE_ALLOC(actual, name)                                       \
    _Static_assert((actual) == SCALANATIVE_INLINE_ALLOC_##name,                \
                   "generated code expects another " #name)

CHECK_INLINE_ALLOC(offsetof(MutatorThread, allocator),
                   MUTATOR_THREAD_ALLOCATOR);
CHECK_INLINE_ALLOC(offsetof(Allocator, bytemap), ALLOCATOR_BYTEMAP);
CHECK_INLINE_ALLOC(offsetof(Allocator, cursor), ALLOCATOR_CURSOR);
CHECK_INLINE_ALLOC(offsetof(Allocator, limit), ALLOCATOR_LIMIT);
CHECK_INLINE_ALLOC(offsetof(Bytemap, firstAddress), BYTEMAP_FIRST_ADDRESS);
CHECK_INLINE_ALLOC(offsetof(Bytemap, data), BYTEMAP_DATA);
CHECK_INLINE_ALLOC(ALLOCATION_ALIGNMENT, ALIGNMENT);
CHECK_INLINE_ALLOC(om_allocated, OBJECT_ALLOCATED);
CHECK_INLINE_ALLOC(LARGE_BLOCK_SIZE, MAX_SIZE);

#undef CHECK_INLINE_ALLOC
#endif

#endif // IMMIX_COMMIX_ALLOCATION_FAST_PATH_H
