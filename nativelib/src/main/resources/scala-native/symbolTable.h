#ifndef SCALANATIVE_SYMBOL_TABLE_H
#define SCALANATIVE_SYMBOL_TABLE_H

#include <stddef.h>
#include <stdint.h>

/* Codegen emits the table everywhere but on Apple platforms, keep in sync
 * with Config.usesSymbolTable. */
#if !defined(__APPLE__)
#define SCALANATIVE_SYMBOL_TABLE
#endif

/* Thumb function symbols and relocations have bit 0 set, mask it to get the
 * address of the first instruction. */
#if defined(__arm__)
#define SCALANATIVE_THUMB_BIT ((uintptr_t)1)
#else
#define SCALANATIVE_THUMB_BIT ((uintptr_t)0)
#endif

/* Names the Scala method containing ip using the table emitted by the
 * compiler. start is the exact start address of the enclosing function when
 * known (e.g. from unwind info), 0 otherwise. The name has the form
 * _SM<len><class>D<len><method>E, as understood by SymbolFormatter, or the
 * plain name of functions with C names.
 * Returns 0 on success, -1 if ip is not in a known Scala method. */
int scalanative_symbol_table_lookup(uintptr_t ip, uintptr_t start, char *buffer,
                                    size_t length, size_t *offset);

#endif
