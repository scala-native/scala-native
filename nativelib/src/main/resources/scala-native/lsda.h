#ifndef SCALANATIVE_LSDA_H
#define SCALANATIVE_LSDA_H

/* Reader of the exception table (LSDA) LLVM emits for functions with Itanium
 * style landing pads, shared by the C exception handling of Unix and Windows.
 */

#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef const uint8_t *LSDA_ptr;

static inline uint64_t read_uleb_128(LSDA_ptr *data) {
    uint64_t result = 0;
    int shift = 0;
    uint8_t byte = 0;
    do {
        byte = **data;
        (*data)++;
        result |= (uint64_t)(byte & 0x7f) << shift;
        shift += 7;
    } while (byte & 0x80);
    return result;
}

static inline int64_t read_sleb_128(LSDA_ptr *data) {
    uint64_t result = 0;
    int shift = 0;
    uint8_t byte = 0;
    do {
        byte = **data;
        (*data)++;
        result |= (uint64_t)(byte & 0x7f) << shift;
        shift += 7;
    } while (byte & 0x80);
    if ((byte & 0x40) && shift < 64)
        result |= ~(uint64_t)0 << shift;
    return (int64_t)result;
}

static inline uint64_t read_call_site_value(LSDA_ptr *data, uint8_t encoding) {
    switch (encoding) {
    case 0x01: // DW_EH_PE_uleb128: LLVM's default call-site encoding.
        return read_uleb_128(data);
    case 0x02: { // DW_EH_PE_udata2: compact fixed-width call-site offsets.
        uint16_t result;
        memcpy(&result, *data, sizeof(result));
        *data += sizeof(result);
        return result;
    }
    case 0x03: { // DW_EH_PE_udata4: used by LLVM's RISC-V backend.
        uint32_t result;
        memcpy(&result, *data, sizeof(result));
        *data += sizeof(result);
        return result;
    }
    case 0x04: { // DW_EH_PE_udata8: large fixed-width call-site offsets.
        uint64_t result;
        memcpy(&result, *data, sizeof(result));
        *data += sizeof(result);
        return result;
    }
    default:
        fprintf(stderr,
                "ScalaNative Fatal Error: Unsupported LSDA call-site encoding "
                "during exception handling: 0x%02x\n",
                encoding);
        abort();
    }
}

typedef struct CallSite {
    uintptr_t landingPad; // 0 if the call site has none
    uint8_t handlerType;  // Selector of the first handler, 0 if none
    bool hasCleanup;      // A cleanup action in the chain
} CallSite;

/* Finds the call site of the frame's IP in its LSDA. */
static inline void findCallSite(LSDA_ptr lsda, uintptr_t funcStart,
                                uintptr_t ip, CallSite *result) {
    result->landingPad = 0;
    result->handlerType = 0;
    result->hasCleanup = false;
    if (lsda == NULL)
        return;
    // The call returns to IP, the call itself is one byte earlier
    ip = ip - 1 - funcStart;

    // Header: landing pad base encoding (omitted), type table encoding and
    // offset, call-site table encoding and length.
    uint8_t typeEncoding = lsda[1];
    lsda += 2;
    if (typeEncoding != 0xff)
        (void)read_uleb_128(&lsda);
    uint8_t callSiteEncoding = *lsda++;
    uint64_t callSiteTableLength = read_uleb_128(&lsda);
    LSDA_ptr callSite = lsda;
    LSDA_ptr callSiteTableEnd = lsda + callSiteTableLength;
    LSDA_ptr actionTable = callSiteTableEnd;

    // The call-site table is sorted by start address
    while (callSite < callSiteTableEnd) {
        uint64_t start = read_call_site_value(&callSite, callSiteEncoding);
        uint64_t length = read_call_site_value(&callSite, callSiteEncoding);
        uint64_t landingPad = read_call_site_value(&callSite, callSiteEncoding);
        uint64_t action = read_uleb_128(&callSite);
        if (ip < start)
            return;
        if (ip >= start + length)
            continue;
        if (landingPad == 0)
            return;
        result->landingPad = funcStart + landingPad;
        if (action == 0) {
            result->hasCleanup = true;
            return;
        }
        // The first handler of the action chain, and whether it has a cleanup
        LSDA_ptr entry = actionTable + action - 1;
        while (true) {
            uint8_t typeIndex = *entry++;
            LSDA_ptr next = entry;
            int64_t nextOffset = read_sleb_128(&next);
            if (typeIndex == 0)
                result->hasCleanup = true;
            else if (result->handlerType == 0)
                result->handlerType = typeIndex;
            if (nextOffset == 0)
                return;
            entry += nextOffset;
        }
    }
}

#endif // SCALANATIVE_LSDA_H
