#ifndef MEMORYMAP_H
#define MEMORYMAP_H

#include "shared/GCTypes.h"
#include <stddef.h>
#include <stdbool.h>

word_t *memoryMap(size_t memorySize);
bool memoryCommit(void *ref, size_t memorySize);
// Gives the pages of a mapped range back to the OS. They read as zero when
// used again, on Windows after memoryCommit.
bool memoryDecommit(void *address, size_t memorySize);
size_t memoryPageSize(void);

word_t *memoryMapPrealloc(size_t memorySize, size_t doPrealloc);

int memoryUnmap(void *address, size_t memorySize);

word_t *memoryMapOrExitOnError(size_t memorySize);

void memoryUnmapOrExitOnError(void *address, size_t memorySize);

#endif // MEMORYMAP_H
