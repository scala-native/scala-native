#ifndef IMMIX_COMMIX_OBJECT_SIZE_H
#define IMMIX_COMMIX_OBJECT_SIZE_H

#include <stddef.h>
#include "objectHeader.h"
#include "immix_commix/CommonConstants.h"
#include "immix_commix/utils/MathUtils.h"

typedef struct Chunk Chunk;

/* Free memory of the large allocator */
struct Chunk {
    void *nothing;
    size_t size;
    Chunk *next;
};

/* Size of the memory allocated for an object or an array */
static inline size_t Object_Size(const Object *object) {
    if (Object_IsArray(object)) {
        ArrayHeader *arrayHeader = (ArrayHeader *)object;
        size_t size = sizeof(ArrayHeader) +
                      (size_t)arrayHeader->length * Array_Stride(arrayHeader);
        return MathUtils_RoundToNextMultiple(size, ALLOCATION_ALIGNMENT);
    } else {
        return MathUtils_RoundToNextMultiple((size_t)Object_Rtti(object)->size,
                                             ALLOCATION_ALIGNMENT);
    }
}

#endif // IMMIX_COMMIX_OBJECT_SIZE_H
