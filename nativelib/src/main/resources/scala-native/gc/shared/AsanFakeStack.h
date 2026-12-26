#ifndef ASAN_FAKE_STACK_H
#define ASAN_FAKE_STACK_H

#include <stdbool.h>
#include <stddef.h>

// Check if this is compiled with -fsanitize=address
#if defined(__has_feature)
#if __has_feature(address_sanitizer)
#define SN_ASAN_FAKE_STACK 1
#endif
#endif

#ifdef SN_ASAN_FAKE_STACK
#include <sanitizer/asan_interface.h>
#include <sanitizer/common_interface_defs.h>
#endif

// wrappers for
// https://github.com/llvm/llvm-project/blob/3889c5d7d3570b6f858c91b4d08cf0843c0fa229/compiler-rt/include/sanitizer/asan_interface.h#L345-L373

static inline void *AsanFakeStack_current(void) {
#ifdef SN_ASAN_FAKE_STACK
    return __asan_get_current_fake_stack();
#else
    return NULL;
#endif
}

/* The address on the real stack of the frame that holds addr. With ASan's
 * detect_stack_use_after_return, a local whose address escapes is in a frame
 * of the fake stack, allocated apart from the thread's stack: stack bounds
 * must not be taken from it. Use __builtin_frame_address(0) where possible.
 */
static inline void *AsanFakeStack_onRealStack(void *addr) {
#ifdef SN_ASAN_FAKE_STACK
    void *fakeStack = __asan_get_current_fake_stack();
    if (fakeStack != NULL) {
        void *real = __asan_addr_is_in_fake_stack(fakeStack, addr, NULL, NULL);
        if (real != NULL)
            return real;
    }
#endif
    return addr;
}

static inline bool AsanFakeStack_frame(void *fakeStack, void *addr,
                                       void **begin, void **end) {
#ifdef SN_ASAN_FAKE_STACK
    if (fakeStack == NULL || addr == NULL)
        return false;
    return __asan_addr_is_in_fake_stack(fakeStack, addr, begin, end) != NULL;
#else
    (void)fakeStack;
    (void)addr;
    (void)begin;
    (void)end;
    return false;
#endif
}

/* A stack that code switches to and from, as ASan has to know it. Every stack
 * has its own fake stack, which ASan allocates when it is first needed. */
typedef struct AsanFiber {
#ifdef SN_ASAN_FAKE_STACK
    const void *low; // of a stack created by the OS, set when it is first left
    size_t size;
#endif
    void *fakeStack; // while the stack does not run
} AsanFiber;

static inline void AsanFiber_init(AsanFiber *self, void *low, void *high) {
#ifdef SN_ASAN_FAKE_STACK
    self->low = low;
    self->size = (size_t)((char *)high - (char *)low);
#else
    (void)low;
    (void)high;
#endif
    self->fakeStack = NULL;
}

// Before the switch from `self` to `target`. ASan uses no fake stack until
// AsanFiber_arrive.
static inline void AsanFiber_leave(AsanFiber *self, AsanFiber *target) {
#ifdef SN_ASAN_FAKE_STACK
    __sanitizer_start_switch_fiber(&self->fakeStack, target->low, target->size);
#else
    (void)self;
    (void)target;
#endif
}

// After the switch, on the stack of `self`.
static inline void AsanFiber_arrive(AsanFiber *self, AsanFiber *from) {
#ifdef SN_ASAN_FAKE_STACK
    __sanitizer_finish_switch_fiber(self->fakeStack, &from->low, &from->size);
    self->fakeStack = NULL;
#else
    (void)self;
    (void)from;
#endif
}

// Forgets the frames of a stack that does not run. It may have been left with
// frames on it, which never return.
static inline void AsanFiber_reset(AsanFiber *self) {
#ifdef SN_ASAN_FAKE_STACK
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
#else
    (void)self;
#endif
}

/* Drops the frames below the caller's, which are left without returning. */
static inline void AsanFakeStack_leaveFrames(void) {
#ifdef SN_ASAN_FAKE_STACK
    __asan_handle_no_return();
#endif
}

static inline void Asan_unpoison(void *addr, size_t size) {
#ifdef SN_ASAN_FAKE_STACK
    __asan_unpoison_memory_region(addr, size);
#else
    (void)addr;
    (void)size;
#endif
}

#endif
