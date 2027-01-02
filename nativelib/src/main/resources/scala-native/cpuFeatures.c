// Detects features of the CPU that runs the program, see
// scala.scalanative.meta.CpuFeatures.
//
// The result is an array of words with a bit for each feature, as the CPU or
// the operating system reports them. nir.TargetFeature knows which bits belong
// to which feature, keep the order of words in sync with it. The first word has
// the state of the CPU that the operating system preserves, features that use
// other registers can't be used.

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#if defined(__x86_64__) || defined(__i386__)

#include <cpuid.h>

enum {
    XCR0,
    LEAF1_ECX,
    LEAF1_EDX,
    LEAF7_EBX,
    LEAF7_ECX,
    LEAF7_EDX,
    LEAF7_SUB1_EAX,
    LEAF7_SUB1_EDX,
    LEAF13_SUB1_EAX,
    EXTENDED1_ECX,
    EXTENDED8_EBX,
    WORDS
};

#define XCR0_AVX 0x6u     // XMM, YMM
#define XCR0_AVX512 0xe0u // opmask, ZMM

static uint32_t readXcr0(void) {
    uint32_t eax, edx;
    __asm__ volatile("xgetbv" : "=a"(eax), "=d"(edx) : "c"(0));
#if defined(__APPLE__)
    // macOS enables AVX-512 when a thread first uses it
    if ((eax & XCR0_AVX) == XCR0_AVX)
        eax |= XCR0_AVX512;
#endif
    return eax;
}

static void detect(uint32_t *words) {
    unsigned int eax, ebx, ecx, edx;
    if (__get_cpuid(1, &eax, &ebx, &ecx, &edx)) {
        words[LEAF1_ECX] = ecx;
        words[LEAF1_EDX] = edx;
        if (ecx & bit_OSXSAVE)
            words[XCR0] = readXcr0();
    }
    if (__get_cpuid_count(7, 0, &eax, &ebx, &ecx, &edx)) {
        unsigned int lastSubleaf = eax;
        words[LEAF7_EBX] = ebx;
        words[LEAF7_ECX] = ecx;
        words[LEAF7_EDX] = edx;
        if (lastSubleaf >= 1 &&
            __get_cpuid_count(7, 1, &eax, &ebx, &ecx, &edx)) {
            words[LEAF7_SUB1_EAX] = eax;
            words[LEAF7_SUB1_EDX] = edx;
        }
    }
    if (__get_cpuid_count(13, 1, &eax, &ebx, &ecx, &edx))
        words[LEAF13_SUB1_EAX] = eax;
    if (__get_cpuid(0x80000001, &eax, &ebx, &ecx, &edx))
        words[EXTENDED1_ECX] = ecx;
    if (__get_cpuid(0x80000008, &eax, &ebx, &ecx, &edx))
        words[EXTENDED8_EBX] = ebx;
}

#elif defined(__aarch64__)

// The state of the CPU is always preserved, or the feature is not reported
enum { UNUSED_STATE, HWCAP_LOW, HWCAP_HIGH, HWCAP2_LOW, HWCAP2_HIGH, WORDS };

#if defined(__linux__) ||                                                      \
    ((defined(__FreeBSD__) || defined(__OpenBSD__)) && __has_include(<sys/auxv.h>))

#include <sys/auxv.h>

static uint64_t readAux(int type) {
#if defined(__linux__)
    return getauxval(type);
#else
    unsigned long value = 0;
    return elf_aux_info(type, &value, sizeof(value)) == 0 ? value : 0;
#endif
}

static void detect(uint32_t *words) {
    uint64_t hwcap = readAux(AT_HWCAP);
    uint64_t hwcap2 = readAux(AT_HWCAP2);
    words[HWCAP_LOW] = (uint32_t)hwcap;
    words[HWCAP_HIGH] = (uint32_t)(hwcap >> 32);
    words[HWCAP2_LOW] = (uint32_t)hwcap2;
    words[HWCAP2_HIGH] = (uint32_t)(hwcap2 >> 32);
}

#elif defined(__APPLE__) || defined(_WIN32)

// Other systems report features one by one, they are translated to the bits
// that Linux uses.
#define HWCAP_AES (1ull << 3)
#define HWCAP_PMULL (1ull << 4)
#define HWCAP_SHA1 (1ull << 5)
#define HWCAP_SHA2 (1ull << 6)
#define HWCAP_CRC32 (1ull << 7)
#define HWCAP_ATOMICS (1ull << 8)
#define HWCAP_FPHP (1ull << 9)
#define HWCAP_ASIMDHP (1ull << 10)
#define HWCAP_ASIMDRDM (1ull << 12)
#define HWCAP_JSCVT (1ull << 13)
#define HWCAP_FCMA (1ull << 14)
#define HWCAP_LRCPC (1ull << 15)
#define HWCAP_DCPOP (1ull << 16)
#define HWCAP_SHA3 (1ull << 17)
#define HWCAP_ASIMDDP (1ull << 20)
#define HWCAP_SHA512 (1ull << 21)
#define HWCAP_SVE (1ull << 22)
#define HWCAP_ASIMDFHM (1ull << 23)
#define HWCAP_DIT (1ull << 24)
#define HWCAP_USCAT (1ull << 25)
#define HWCAP_ILRCPC (1ull << 26)
#define HWCAP_FLAGM (1ull << 27)
#define HWCAP_SB (1ull << 29)
#define HWCAP_PACA (1ull << 30)
#define HWCAP_PACG (1ull << 31)
#define HWCAP2_DCPODP (1ull << 0)
#define HWCAP2_SVE2 (1ull << 1)
#define HWCAP2_FLAGM2 (1ull << 7)
#define HWCAP2_FRINT (1ull << 8)
#define HWCAP2_SVEF32MM (1ull << 10)
#define HWCAP2_SVEF64MM (1ull << 11)
#define HWCAP2_I8MM (1ull << 13)
#define HWCAP2_BF16 (1ull << 14)
#define HWCAP2_BTI (1ull << 17)
#define HWCAP2_MTE (1ull << 18)
#define HWCAP2_SME (1ull << 23)
#define HWCAP2_SME_I16I64 (1ull << 24)
#define HWCAP2_SME_F64F64 (1ull << 25)
#define HWCAP2_WFXT (1ull << 31)
#define HWCAP2_CSSC (1ull << 34)
#define HWCAP2_SME2 (1ull << 37)

typedef struct {
#if defined(__APPLE__)
    const char *name;
#else
    unsigned long name;
#endif
    int lowWord; // the next one has the high bits
    uint64_t bits;
} Feature;

#if defined(__APPLE__)

#include <sys/sysctl.h>

#define FEATURE(name) "hw.optional.arm.FEAT_" name
static const Feature allFeatures[] = {
    {FEATURE("AES"), HWCAP_LOW, HWCAP_AES},
    {FEATURE("PMULL"), HWCAP_LOW, HWCAP_PMULL},
    {FEATURE("SHA1"), HWCAP_LOW, HWCAP_SHA1},
    {FEATURE("SHA256"), HWCAP_LOW, HWCAP_SHA2},
    {FEATURE("CRC32"), HWCAP_LOW, HWCAP_CRC32},
    {FEATURE("LSE"), HWCAP_LOW, HWCAP_ATOMICS},
    {FEATURE("FP16"), HWCAP_LOW, HWCAP_FPHP | HWCAP_ASIMDHP},
    {FEATURE("RDM"), HWCAP_LOW, HWCAP_ASIMDRDM},
    {FEATURE("JSCVT"), HWCAP_LOW, HWCAP_JSCVT},
    {FEATURE("FCMA"), HWCAP_LOW, HWCAP_FCMA},
    {FEATURE("LRCPC"), HWCAP_LOW, HWCAP_LRCPC},
    {FEATURE("DPB"), HWCAP_LOW, HWCAP_DCPOP},
    {FEATURE("SHA3"), HWCAP_LOW, HWCAP_SHA3},
    {FEATURE("DotProd"), HWCAP_LOW, HWCAP_ASIMDDP},
    {FEATURE("SHA512"), HWCAP_LOW, HWCAP_SHA512},
    {FEATURE("FHM"), HWCAP_LOW, HWCAP_ASIMDFHM},
    {FEATURE("DIT"), HWCAP_LOW, HWCAP_DIT},
    {FEATURE("LSE2"), HWCAP_LOW, HWCAP_USCAT},
    {FEATURE("LRCPC2"), HWCAP_LOW, HWCAP_ILRCPC},
    {FEATURE("FlagM"), HWCAP_LOW, HWCAP_FLAGM},
    {FEATURE("SB"), HWCAP_LOW, HWCAP_SB},
    {FEATURE("PAuth"), HWCAP_LOW, HWCAP_PACA | HWCAP_PACG},
    {FEATURE("DPB2"), HWCAP2_LOW, HWCAP2_DCPODP},
    {FEATURE("FlagM2"), HWCAP2_LOW, HWCAP2_FLAGM2},
    {FEATURE("FRINTTS"), HWCAP2_LOW, HWCAP2_FRINT},
    {FEATURE("I8MM"), HWCAP2_LOW, HWCAP2_I8MM},
    {FEATURE("BF16"), HWCAP2_LOW, HWCAP2_BF16},
    {FEATURE("BTI"), HWCAP2_LOW, HWCAP2_BTI},
    {FEATURE("MTE2"), HWCAP2_LOW, HWCAP2_MTE},
    {FEATURE("SME"), HWCAP2_LOW, HWCAP2_SME},
    {FEATURE("SME_I16I64"), HWCAP2_LOW, HWCAP2_SME_I16I64},
    {FEATURE("SME_F64F64"), HWCAP2_LOW, HWCAP2_SME_F64F64},
    {FEATURE("WFxT"), HWCAP2_LOW, HWCAP2_WFXT},
    {FEATURE("CSSC"), HWCAP2_LOW, HWCAP2_CSSC},
    {FEATURE("SME2"), HWCAP2_LOW, HWCAP2_SME2},
};
#undef FEATURE

static bool isPresent(const char *name) {
    int value = 0;
    size_t size = sizeof(value);
    return sysctlbyname(name, &value, &size, NULL, 0) == 0 && value != 0;
}

#else

#define WIN32_LEAN_AND_MEAN
#include <windows.h>

// Arguments of IsProcessorFeaturePresent, PF_ARM_*_AVAILABLE in winnt.h.
// Older SDKs do not define all of them.
enum {
    WINDOWS_CRYPTO = 30,
    WINDOWS_CRC32 = 31,
    WINDOWS_ATOMIC = 34,
    WINDOWS_DP = 43,
    WINDOWS_JSCVT = 44,
    WINDOWS_LRCPC = 45,
    WINDOWS_SVE = 46,
    WINDOWS_SVE2 = 47,
    WINDOWS_SVE_F32MM = 58,
    WINDOWS_SVE_F64MM = 59,
    WINDOWS_LSE2 = 62,
    WINDOWS_SHA3 = 64,
    WINDOWS_SHA512 = 65,
    WINDOWS_I8MM = 66,
    WINDOWS_FP16 = 67,
    WINDOWS_BF16 = 68,
    WINDOWS_SME = 70,
    WINDOWS_SME2 = 71,
    WINDOWS_SME_F64F64 = 85,
    WINDOWS_SME_I16I64 = 86,
};

static const Feature allFeatures[] = {
    {WINDOWS_CRYPTO, HWCAP_LOW,
     HWCAP_AES | HWCAP_PMULL | HWCAP_SHA1 | HWCAP_SHA2},
    {WINDOWS_CRC32, HWCAP_LOW, HWCAP_CRC32},
    {WINDOWS_ATOMIC, HWCAP_LOW, HWCAP_ATOMICS},
    // There is no flag for RDM. Dot product needs Armv8.1, which has it.
    {WINDOWS_DP, HWCAP_LOW, HWCAP_ASIMDDP | HWCAP_ASIMDRDM},
    {WINDOWS_JSCVT, HWCAP_LOW, HWCAP_JSCVT},
    {WINDOWS_LRCPC, HWCAP_LOW, HWCAP_LRCPC},
    {WINDOWS_SVE, HWCAP_LOW, HWCAP_SVE},
    {WINDOWS_SVE2, HWCAP2_LOW, HWCAP2_SVE2},
    {WINDOWS_SVE_F32MM, HWCAP2_LOW, HWCAP2_SVEF32MM},
    {WINDOWS_SVE_F64MM, HWCAP2_LOW, HWCAP2_SVEF64MM},
    {WINDOWS_LSE2, HWCAP_LOW, HWCAP_USCAT},
    {WINDOWS_SHA3, HWCAP_LOW, HWCAP_SHA3},
    {WINDOWS_SHA512, HWCAP_LOW, HWCAP_SHA512},
    {WINDOWS_I8MM, HWCAP2_LOW, HWCAP2_I8MM},
    {WINDOWS_FP16, HWCAP_LOW, HWCAP_FPHP | HWCAP_ASIMDHP},
    {WINDOWS_BF16, HWCAP2_LOW, HWCAP2_BF16},
    {WINDOWS_SME, HWCAP2_LOW, HWCAP2_SME},
    {WINDOWS_SME2, HWCAP2_LOW, HWCAP2_SME2},
    {WINDOWS_SME_F64F64, HWCAP2_LOW, HWCAP2_SME_F64F64},
    {WINDOWS_SME_I16I64, HWCAP2_LOW, HWCAP2_SME_I16I64},
};

// Versions of Windows that do not know a feature return FALSE
static bool isPresent(unsigned long feature) {
    return IsProcessorFeaturePresent(feature);
}

#endif

static void detect(uint32_t *words) {
    for (size_t i = 0; i < sizeof(allFeatures) / sizeof(allFeatures[0]); i++) {
        const Feature *feature = &allFeatures[i];
        if (isPresent(feature->name)) {
            words[feature->lowWord] |= (uint32_t)feature->bits;
            words[feature->lowWord + 1] |= (uint32_t)(feature->bits >> 32);
        }
    }
}

#else

static void detect(uint32_t *words) { (void)words; }

#endif

#elif defined(__riscv)

// VECTOR_BITS is 2 * VLEN - 1, where VLEN is the size of registers in bits
enum { STATE, EXTENSIONS_LOW, EXTENSIONS_HIGH, VECTOR_BITS, WORDS };

#if defined(__linux__)

#include <sys/auxv.h>
#include <unistd.h>

// Older headers do not have these
#define SYSCALL_RISCV_HWPROBE 258
#define HWPROBE_KEY_IMA_EXT_0 4
#define HWPROBE_IMA_V (1ull << 2)
#define HWCAP_V (1ul << ('V' - 'A'))

typedef struct {
    int64_t key;
    uint64_t value;
} HwprobePair;

static void detect(uint32_t *words) {
    // Features of all CPUs that are online
    HwprobePair extensions = {HWPROBE_KEY_IMA_EXT_0, 0};
    // Kernels before 6.4 fail, and the ones that do not know the key replace it
    if (syscall(SYSCALL_RISCV_HWPROBE, &extensions, 1, 0, NULL, 0) != 0 ||
        extensions.key != HWPROBE_KEY_IMA_EXT_0)
        return;
    words[EXTENSIONS_LOW] = (uint32_t)extensions.value;
    words[EXTENSIONS_HIGH] = (uint32_t)(extensions.value >> 32);
    // hwprobe tells about the CPU also when the system does not let programs
    // use vectors, and AT_HWCAP can have V for the draft of the extension,
    // which is not compatible and has no vlenb.
    if ((extensions.value & HWPROBE_IMA_V) && (getauxval(AT_HWCAP) & HWCAP_V)) {
        unsigned long registerBytes;
        // vlenb, by its number because this file is compiled without vectors
        __asm__("csrr %0, 0xc22" : "=r"(registerBytes));
        words[STATE] = 1;
        words[VECTOR_BITS] = (uint32_t)(registerBytes * 16 - 1);
    }
}

#else

static void detect(uint32_t *words) { (void)words; }

#endif

#else

// There are no features to check for
enum { WORDS = 1 };
static void detect(uint32_t *words) { (void)words; }

#endif

// Called by CpuFeatureDetection, and before by the GC on x86-64. The result is
// always the same.
const uint32_t *scalanative_detectCpuFeatures(void) {
    static uint32_t words[WORDS];
    detect(words);
    return words;
}
