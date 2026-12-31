// MemoryMap.c is used by all GCs and Zone

#include "shared/MemoryMap.h"

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>

#else // Unix
#include <sys/mman.h>
#include <unistd.h>
// Darwin defines MAP_ANON instead of MAP_ANONYMOUS
#if !defined(MAP_ANONYMOUS) && defined(MAP_ANON)
#define MAP_ANONYMOUS MAP_ANON
#endif

// Allow read and write
#define HEAP_MEM_PROT (PROT_READ | PROT_WRITE)

#ifndef MAP_NORESERVE
#define MAP_NORESERVE 0
#endif

// MAP_POPULATE is linux exclusive. We will use madvice.
#ifndef __linux__
#define MAP_POPULATE 0
#endif

// Map private anonymous memory, and prevent from reserving swap
#define HEAP_MEM_FLAGS (MAP_NORESERVE | MAP_PRIVATE | MAP_ANONYMOUS)
#define HEAP_MEM_FLAGS_PREALLOC                                                \
    (MAP_NORESERVE | MAP_PRIVATE | MAP_ANONYMOUS | MAP_POPULATE)

// Map anonymous memory (not a file)
#define HEAP_MEM_FD -1
#define HEAP_MEM_FD_OFFSET 0
#endif // Unix

word_t *memoryMap(size_t memorySize) {
#ifdef _WIN32
    // On Windows only reserve given chunk of memory. It should be explicitly
    // committed later.
    // We don't use MAP_PHYSICAL flag to prevent usage of swap file, since it
    // supports only 32-bit address space and is in most cases not recommended.
    return VirtualAlloc(NULL, memorySize, MEM_RESERVE, PAGE_NOACCESS);
#else // Unix
    word_t *addr = mmap(NULL, memorySize, HEAP_MEM_PROT, HEAP_MEM_FLAGS,
                        HEAP_MEM_FD, HEAP_MEM_FD_OFFSET);
    if (addr == MAP_FAILED)
        return NULL;
    return addr;
#endif
}

int memoryUnmap(void *address, size_t memorySize) {
#ifdef _WIN32
    return VirtualFree(address, memorySize, MEM_RELEASE);
#else // Unix
    return munmap(address, memorySize);
#endif
}

word_t *memoryMapPrealloc(size_t memorySize, size_t doPrealloc) {
#ifdef _WIN32
    // No special pre-alloc support on Windows is needed
    return memoryMap(memorySize);
#else // Unix
    if (!doPrealloc) {
        return memoryMap(memorySize);
    }
    word_t *addr =
        mmap(NULL, memorySize, HEAP_MEM_PROT, HEAP_MEM_FLAGS_PREALLOC,
             HEAP_MEM_FD, HEAP_MEM_FD_OFFSET);
    if (addr == MAP_FAILED)
        return NULL;
#ifndef __linux__
    // if we are not on linux the next best thing we can do is to mark the pages
    // as MADV_WILLNEED but only if doPrealloc is enabled.
    madvise(addr, memorySize, MADV_WILLNEED);
#endif // __linux__

    return addr;
#endif // !_WIN32
}

bool memoryCommit(void *ref, size_t memorySize) {
#ifdef _WIN32
    return VirtualAlloc(ref, memorySize, MEM_COMMIT, PAGE_READWRITE) != NULL;
#else
    // No need for committing on UNIX
    return true;
#endif
}

bool memoryDecommit(void *address, size_t memorySize) {
#ifdef _WIN32
    return VirtualFree(address, memorySize, MEM_DECOMMIT);
#elif defined(__linux__)
    return madvise(address, memorySize, MADV_DONTNEED) == 0;
#else
    // MADV_DONTNEED and MADV_FREE keep the pages resident until there is
    // memory pressure on macOS and the BSDs, and their contents undefined.
    return mmap(address, memorySize, HEAP_MEM_PROT, HEAP_MEM_FLAGS | MAP_FIXED,
                HEAP_MEM_FD, HEAP_MEM_FD_OFFSET) == address;
#endif
}

size_t memoryPageSize(void) {
    static size_t pageSize = 0;
    if (pageSize == 0) {
#ifdef _WIN32
        SYSTEM_INFO info;
        GetSystemInfo(&info);
        pageSize = info.dwPageSize;
#else
        pageSize = (size_t)sysconf(_SC_PAGESIZE);
#endif
    }
    return pageSize;
}

#include <stdio.h>
#include <stdlib.h>
#include "shared/Log.h"

static void exitWithOutOfMemory() {
    GC_LOG_ERROR("Out of heap space");
    exit(1);
}

word_t *memoryMapOrExitOnError(size_t memorySize) {
    word_t *memory = memoryMap(memorySize);
    if (memory == NULL) {
        exitWithOutOfMemory();
    }
#ifdef _WIN32
    if (!memoryCommit(memory, memorySize)) {
        exitWithOutOfMemory();
    };
#endif // _WIN32
    return memory;
}

static void exitWithFailToUnmapMemory() {
    GC_LOG_ERROR("Failed to unmap memory");
    exit(1);
}

void memoryUnmapOrExitOnError(void *address, size_t memorySize) {
#ifdef _WIN32
    bool succeeded = memoryUnmap(address, memorySize);
    if (!succeeded) {
        exitWithFailToUnmapMemory();
    }
#else // Unix
    int ret = memoryUnmap(address, memorySize);
    if (ret != 0) {
        exitWithFailToUnmapMemory();
    }
#endif
}
