#if defined(SCALANATIVE_COMPILE_ALWAYS) ||                                     \
    defined(__SCALANATIVE_JAVALIB_STRING_CODING)

// Bulk Latin1 <-> UTF-16 loops of java.lang.String, written in C so that
// they vectorize (Scala loops carry safepoint polls).

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

void scalanative_string_inflate(const uint8_t *src, uint16_t *dst, size_t len) {
    for (size_t i = 0; i < len; i++)
        dst[i] = src[i];
}

void scalanative_string_narrow(const uint16_t *src, uint8_t *dst, size_t len) {
    for (size_t i = 0; i < len; i++)
        dst[i] = (uint8_t)src[i];
}

// Index of the first Latin1 byte of `l` that differs from the char of `u`,
// or `len`; compares 32-char blocks and scans only a block that differs
size_t scalanative_string_latin1_mismatch_utf16(const uint8_t *l,
                                                const uint16_t *u, size_t len) {
    size_t i = 0;
    for (; i + 32 <= len; i += 32) {
        uint16_t acc = 0;
        for (size_t j = 0; j < 32; j++)
            acc |= (uint16_t)(l[i + j] ^ u[i + j]);
        if (acc)
            break;
    }
    for (; i < len; i++)
        if (l[i] != u[i])
            return i;
    return len;
}

// Length of the run of bytes < 0x80 at the start of `src`; checks 64-byte
// blocks and scans only the first block that is not all ASCII
size_t scalanative_string_ascii_prefix(const uint8_t *src, size_t len) {
    size_t i = 0;
    for (; i + 64 <= len; i += 64) {
        uint8_t acc = 0;
        for (size_t j = 0; j < 64; j++)
            acc |= src[i + j];
        if (acc & 0x80)
            break;
    }
    while (i < len && src[i] < 0x80)
        i++;
    return i;
}

// Number of bytes >= 0x80
size_t scalanative_string_count_high(const uint8_t *src, size_t len) {
    size_t n = 0;
    for (size_t i = 0; i < len; i++)
        n += src[i] >> 7;
    return n;
}

// Whether every char is <= 0xFF; stops at the first block that is not
bool scalanative_string_is_latin1(const uint16_t *src, size_t len) {
    size_t i = 0;
    for (; i + 32 <= len; i += 32) {
        uint16_t acc = 0;
        for (size_t j = 0; j < 32; j++)
            acc |= src[i + j];
        if (acc > 0xFF)
            return false;
    }
    uint16_t acc = 0;
    for (; i < len; i++)
        acc |= src[i];
    return acc <= 0xFF;
}

#endif
