#ifndef GC_WRITE_FULLY_H
#define GC_WRITE_FULLY_H

#include <errno.h>
#include <stddef.h>
#ifdef _WIN32
#include <io.h>
#else
#include <unistd.h>
#endif

// What cannot be written is lost, as there is nobody to report it to
static inline void writeFully(int fd, const char *data, size_t length) {
    while (length > 0) {
#ifdef _WIN32
        int count = _write(fd, data, (unsigned int)length);
#else
        ssize_t count = write(fd, data, length);
        if (count < 0 && errno == EINTR)
            continue;
#endif
        if (count <= 0)
            return;
        data += count;
        length -= (size_t)count;
    }
}

#endif // GC_WRITE_FULLY_H
