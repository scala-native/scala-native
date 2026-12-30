#include <stdint.h>

// Tells if a frame that calls it twice was moved in between.
int scalanative_test_stack_offset_in_64_bytes(void) {
    return (int)((uintptr_t)__builtin_frame_address(0) & 63);
}
