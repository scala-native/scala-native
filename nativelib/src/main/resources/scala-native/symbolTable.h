#ifndef SCALANATIVE_SYMBOL_TABLE_H
#define SCALANATIVE_SYMBOL_TABLE_H

#include <stddef.h>
#include <stdint.h>

/* Names the Scala method containing ip using the table emitted by the
 * compiler. start is the exact start address of the enclosing function when
 * known (e.g. from unwind info), 0 otherwise. The name has the form
 * _SM<len><class>D<len><method>E, as understood by SymbolFormatter, or the
 * plain name of functions with C names.
 * Returns 0 on success, -1 if ip is not in a known Scala method. */
int scalanative_symbol_table_lookup(uintptr_t ip, uintptr_t start, char *buffer,
                                    size_t length, size_t *offset);

#endif
