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

// Number of chars in UTF-8 `src` if each is U+0000..U+00FF, else -1. Such
// chars take one byte, or a lead 0xC2/0xC3 and one byte >= 0x80, so this
// counts bytes >= 0x80 in blocks that vectorize (count_high fused with the
// lead check); the decode below checks that leads and continuations
// alternate.
ptrdiff_t scalanative_string_utf8_latin1_length(const uint8_t *src,
                                                size_t len) {
    uint32_t high = 0; // len fits in an Int: narrow lanes vectorize wider
    size_t i = 0;
    while (i < len) {
        size_t end = len - i > 64 ? i + 64 : len;
        uint8_t bad = 0;
        for (; i < end; i++) {
            uint8_t b = src[i];
            high += b >> 7;
            bad |= (b >= 0xC4) | ((b & 0xFE) == 0xC0);
        }
        if (bad)
            return -1;
    }
    return high & 1 ? -1 : (ptrdiff_t)(len - high / 2);
}

// One input byte of the decode below, without branches: a continuation
// byte leaves `j` in place, so the next char overwrites what it stored
static inline void utf8_latin1_step(const uint8_t *src, uint8_t *dst, size_t *i,
                                    size_t *j, unsigned *bad) {
    uint8_t b = src[*i], c = src[*i + 1];
    unsigned lead = (b & 0xFE) == 0xC2, cont = (b & 0xC0) == 0x80;
    *bad |= ((b >> 7) & !lead & !cont) | (lead ^ ((c & 0xC0) == 0x80));
    dst[*j] = b < 0x80 ? b : (uint8_t)(((b & 3) << 6) | (c & 0x3F));
    *j += !cont;
    (*i)++;
}

// Decodes UTF-8 into at most dst_len Latin1 bytes. Returns the bytes
// written, or -1 if a sequence is not a char <= 0xFF or does not fit.
ptrdiff_t scalanative_string_utf8_to_latin1(const uint8_t *src, size_t len,
                                            uint8_t *dst, size_t dst_len) {
    if (len == 0)
        return 0;
    size_t i = 0, j = 0;
    unsigned bad = (src[0] & 0xC0) == 0x80;
    while (i + 1 < len) {
        // Blocks of 8 that leave the last byte for the tail below
        if (i + 9 <= len && j + 8 <= dst_len) {
            if (!(load8(src + i) & ASCII_MASK)) {
                // The byte after the block must not be a continuation
                bad |= (src[i + 8] & 0xC0) == 0x80;
                memcpy(dst + j, src + i, 8);
                i += 8;
                j += 8;
            } else {
                for (int k = 0; k < 8; k++)
                    utf8_latin1_step(src, dst, &i, &j, &bad);
            }
            continue;
        }
        if (j >= dst_len)
            return -1;
        utf8_latin1_step(src, dst, &i, &j, &bad);
    }
    // The last byte: ASCII, or the continuation of a lead checked above
    uint8_t b = src[len - 1];
    if (b < 0x80) {
        if (j >= dst_len)
            return -1;
        dst[j++] = b;
    } else {
        bad |= (b & 0xC0) != 0x80;
    }
    return bad ? -1 : (ptrdiff_t)j;
}

// Number of bytes >= 0x80
size_t scalanative_string_count_high(const uint8_t *src, size_t len) {
    size_t n = 0;
    for (size_t i = 0; i < len; i++)
        n += src[i] >> 7;
    return n;
}

// Number of bytes that UTF-16 `src` takes in UTF-8. Counts the low surrogate
// of a pair as 3 and any other surrogate as 1, so a pair takes 4 bytes, and an
// unpaired surrogate the 1 of its replacement '?'.
int64_t scalanative_string_utf8_length(const uint16_t *src, size_t len) {
    int64_t n = 0;
    uint16_t prev = 0;
    size_t i = 0;
    while (i < len) {
        size_t end = len - i > 4096 ? i + 4096 : len;
        uint16_t acc = 0; // <= 3 * 4096: narrow lanes vectorize wider
        for (; i < end; i++) {
            uint16_t c = src[i];
            uint16_t top = c >> 10; // 0x36: high surrogate, 0x37: low surrogate
            bool one = top == 0x36 || (top == 0x37 && prev != 0x36);
            acc += one ? 1 : 3 - (c < 0x80) - (c < 0x800);
            prev = top;
        }
        n += acc;
    }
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
