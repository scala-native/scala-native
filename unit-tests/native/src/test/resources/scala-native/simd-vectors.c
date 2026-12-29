#include <stdint.h>

/* Larger vectors are passed by pointers */
void scalanative_test_simd_reverse(int32_t *values, int32_t size) {
    for (int32_t i = 0; i < size / 2; i++) {
        int32_t value = values[i];
        values[i] = values[size - 1 - i];
        values[size - 1 - i] = value;
    }
}

#if defined(__x86_64__) || defined(__aarch64__)
typedef int32_t int32x4 __attribute__((vector_size(16)));
typedef uint32_t uint32x4 __attribute__((vector_size(16)));
typedef double float64x2 __attribute__((vector_size(16)));
typedef uint8_t uint8x8 __attribute__((vector_size(8)));
typedef int16_t int16x4 __attribute__((vector_size(8)));
typedef int32_t int32x2 __attribute__((vector_size(8)));
typedef float float32x2 __attribute__((vector_size(8)));

int32x4 scalanative_test_simd_mix(int32x4 a, int32_t scale, int32x4 b) {
    int32x4 result = {a[0] * scale + b[0], a[1] * scale + b[1],
                      a[2] * scale + b[2], a[3] * scale + b[3]};
    return result;
}

double scalanative_test_simd_dot(float64x2 a, float64x2 b) {
    return a[0] * b[0] + a[1] * b[1];
}

int32x2 scalanative_test_simd_mix_halves(uint8x8 a, float32x2 b, int16x4 c) {
    int32x2 result = {a[0] + (int32_t)b[0] + c[0], a[1] + (int32_t)b[1] + c[1]};
    return result;
}

uint32x4 scalanative_test_simd_shift(uint32x4 a) { return a >> 1; }

/* Calls back a function defined in Scala */
extern int32x4 scalanative_test_simd_exported(int32x4 a, int32x4 b);

int32_t scalanative_test_simd_call_exported(void) {
    int32x4 a = {1, 2, 3, 4};
    int32x4 b = {10, 20, 30, 40};
    int32x4 r = scalanative_test_simd_exported(a, b);
    return r[0] + r[1] + r[2] + r[3];
}
#endif
