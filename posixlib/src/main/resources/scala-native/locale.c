#if defined(SCALANATIVE_COMPILE_ALWAYS) || defined(__SCALANATIVE_POSIX_LOCALE)
#ifdef _WIN32
// No Windows support
#else
#if !(defined __STDC_VERSION__) || (__STDC_VERSION__ < 201112L)
#ifndef SCALANATIVE_SUPPRESS_STRUCT_CHECK_WARNING
#warning "Size and order of C structures are not checked when -std < c11."
#endif
#else // POSIX
#include <stddef.h>
#include <locale.h>

#ifdef __APPLE__
#include <xlocale.h>
#endif // __APPLE__

// Symbolic constants

locale_t scalanative_lc_global_locale() { return LC_GLOBAL_LOCALE; }

int scalanative_lc_messages() { return LC_MESSAGES; }

int scalanative_lc_all_mask() { return LC_ALL_MASK; }

int scalanative_lc_collate_mask() { return LC_COLLATE_MASK; }

int scalanative_lc_ctype_mask() { return LC_CTYPE_MASK; }

int scalanative_lc_monetary_mask() { return LC_MONETARY_MASK; }

int scalanative_lc_messages_mask() { return LC_MESSAGES_MASK; }

int scalanative_lc_numeric_mask() { return LC_NUMERIC_MASK; }

int scalanative_lc_time_mask() { return LC_TIME_MASK; }

#endif // POSIX
#endif // ! _WIN32
#endif