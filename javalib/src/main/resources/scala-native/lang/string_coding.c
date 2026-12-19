#if defined(SCALANATIVE_COMPILE_ALWAYS) ||                                     \
    defined(__SCALANATIVE_JAVALIB_STRING_CODING)

// Bulk Latin1 <-> UTF-16 loops of java.lang.String, written in C so that
// they vectorize (Scala loops carry safepoint polls).

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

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

#define ASCII_MASK 0x8080808080808080ULL

static inline uint64_t load8(const uint8_t *p) {
    uint64_t w;
    memcpy(&w, p, 8); // unaligned
    return w;
}

// Number of chars in UTF-8 `src` if each is U+0000..U+00FF, else -1
ptrdiff_t scalanative_string_utf8_latin1_length(const uint8_t *src,
                                                size_t len) {
    size_t i = 0, chars = 0;
    while (i < len) {
        if (i + 8 <= len && !(load8(src + i) & ASCII_MASK)) {
            i += 8;
            chars += 8;
            continue;
        }
        uint8_t b = src[i];
        if (b < 0x80)
            i++;
        else if ((b & 0xFE) == 0xC2 && i + 1 < len &&
                 (src[i + 1] & 0xC0) == 0x80)
            i += 2;
        else
            return -1;
        chars++;
    }
    return (ptrdiff_t)chars;
}

// Decodes UTF-8 that scalanative_string_utf8_latin1_length accepted into at
// most dst_len bytes. Returns the bytes written, or -1 if the input changed
// since and no longer fits.
ptrdiff_t scalanative_string_utf8_to_latin1(const uint8_t *src, size_t len,
                                            uint8_t *dst, size_t dst_len) {
    size_t i = 0, j = 0;
    while (i < len && j < dst_len) {
        if (i + 8 <= len && j + 8 <= dst_len &&
            !(load8(src + i) & ASCII_MASK)) {
            memcpy(dst + j, src + i, 8);
            i += 8;
            j += 8;
            continue;
        }
        uint8_t b = src[i];
        if (b < 0x80) {
            dst[j++] = b;
            i++;
        } else if (i + 1 < len) {
            dst[j++] = (uint8_t)(((b & 3) << 6) | (src[i + 1] & 0x3F));
            i += 2;
        } else {
            break;
        }
    }
    return i == len ? (ptrdiff_t)j : -1;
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
