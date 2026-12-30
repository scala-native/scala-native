#ifndef SN_ASAN_H
#define SN_ASAN_H

/* AddressSanitizer support. With detect_stack_use_after_return, ASan moves a
 * local whose address escapes to a frame of its fake stack, allocated apart
 * from the thread's stack: such frames are GC roots, and stack bounds must not
 * be taken from them (use __builtin_frame_address(0) where possible). Wraps
 * https://github.com/llvm/llvm-project/blob/3889c5d7d3570b6f858c91b4d08cf0843c0fa229/compiler-rt/include/sanitizer/asan_interface.h#L345-L373
 */

#include <stdbool.h>
#include <stddef.h>

#if defined(__has_feature)
#if __has_feature(address_sanitizer)
#define SN_ASAN 1
#endif
#endif

/* A stack that code switches to and from, as ASan has to know it. Every stack
 * has its own fake stack, which ASan allocates when it is first needed. */
typedef struct AsanFiber {
#ifdef SN_ASAN
    const void *low; // of a stack created by the OS, set when it is first left
    size_t size;
#endif
    void *fakeStack; // while the stack does not run
} AsanFiber;

#ifdef SN_ASAN
#include <sanitizer/asan_interface.h>
#include <sanitizer/common_interface_defs.h>

static inline void *AsanFakeStack_current(void) {
    return __asan_get_current_fake_stack();
}

// The address on the real stack of the frame that holds addr.
static inline void *AsanFakeStack_onRealStack(void *addr) {
    void *fakeStack = __asan_get_current_fake_stack();
    void *real =
        fakeStack == NULL
            ? NULL
            : __asan_addr_is_in_fake_stack(fakeStack, addr, NULL, NULL);
    return real != NULL ? real : addr;
}

// Calls scan on each frame of fakeStack that a word of [from, to) points into.
__attribute__((no_sanitize("address"))) static inline void
AsanFakeStack_scanFrames(void (*scan)(void *ctx, void *low, void *high),
                         void *ctx, void *from, void *to, void *fakeStack) {
    if (fakeStack == NULL)
        return;
    for (void **it = from; it < (void **)to; it++) {
        void *begin, *end;
        if (*it != NULL &&
            __asan_addr_is_in_fake_stack(fakeStack, *it, &begin, &end))
            scan(ctx, begin, end);
    }
}

static inline void AsanFiber_init(AsanFiber *self, void *low, void *high) {
    self->low = low;
    self->size = (size_t)((char *)high - (char *)low);
    self->fakeStack = NULL;
}

// Before the switch from `self` to `target`. ASan uses no fake stack until
// AsanFiber_arrive.
static inline void AsanFiber_leave(AsanFiber *self, AsanFiber *target) {
    __sanitizer_start_switch_fiber(&self->fakeStack, target->low, target->size);
}

// After the switch, on the stack of `self`.
static inline void AsanFiber_arrive(AsanFiber *self, AsanFiber *from) {
    __sanitizer_finish_switch_fiber(self->fakeStack, &from->low, &from->size);
    self->fakeStack = NULL;
}

// Forgets the frames of a stack that does not run. It may have been left with
// frames on it, which never return.
static inline void AsanFiber_reset(AsanFiber *self) {
    __asan_unpoison_memory_region(self->low, self->size);
    if (self->fakeStack == NULL)
        return;
    // ASan destroys only the fake stack in use: have it use this one
    void *current;
    const void *low;
    size_t size;
    __sanitizer_start_switch_fiber(&current, self->low, self->size);
    __sanitizer_finish_switch_fiber(self->fakeStack, &low, &size);
    __sanitizer_start_switch_fiber(NULL, low, size);
    __sanitizer_finish_switch_fiber(current, NULL, NULL);
    self->fakeStack = NULL;
}

/* Drops the frames below the caller's, which are left without returning. */
static inline void AsanFakeStack_leaveFrames(void) {
    __asan_handle_no_return();
}

static inline void Asan_unpoison(void *addr, size_t size) {
    __asan_unpoison_memory_region(addr, size);
}

#else
static inline void *AsanFakeStack_current(void) { return NULL; }
static inline void *AsanFakeStack_onRealStack(void *addr) { return addr; }
static inline void
AsanFakeStack_scanFrames(void (*scan)(void *ctx, void *low, void *high),
                         void *ctx, void *from, void *to, void *fakeStack) {}
static inline void AsanFiber_init(AsanFiber *self, void *low, void *high) {
    self->fakeStack = NULL;
}
static inline void AsanFiber_leave(AsanFiber *self, AsanFiber *target) {}
static inline void AsanFiber_arrive(AsanFiber *self, AsanFiber *from) {}
static inline void AsanFiber_reset(AsanFiber *self) {}
static inline void AsanFakeStack_leaveFrames(void) {}
static inline void Asan_unpoison(void *addr, size_t size) {}
#endif // SN_ASAN

#endif
