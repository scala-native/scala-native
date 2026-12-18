#!/usr/bin/env zsh

REV=$1
SCALANATIVE_FOLDER=$(pwd)
LLVM_FOLDER=$SCALANATIVE_FOLDER/llvm
LIBUNWIND_FOLDER=$LLVM_FOLDER/libunwind
TARGET_FOLDER=$SCALANATIVE_FOLDER/nativelib/src/main/resources/scala-native/platform/posix/libunwind

rm -rf "$TARGET_FOLDER"
mkdir -p "$TARGET_FOLDER"

git clone -b $REV --depth 1 https://github.com/llvm/llvm-project.git $LLVM_FOLDER

cp -r "$LIBUNWIND_FOLDER/src/"* "$TARGET_FOLDER/"
cp -r "$LIBUNWIND_FOLDER/include/"* "$TARGET_FOLDER/"

# Not upstream. A clean copy drops these, so reapply them before wrapping.
# 0001: release-fast Linux scripted tests SIGSEGV in _Unwind_RaiseException
#       (clang -O2, exception_object == NULL) without optnone.
# 0002: compact-unwind PAuth-LR, plus the Apple Silicon guards that skip
#       CNTD and autib171615 when the CPU does not implement them.
# 0003: skip ld64.lld's duplicate encoding 0 __unwind_info entries (#4882).
# 0004: cache the Apple arm64 feature sysctls (#5474).
# 0005: look up the unwind sections of our own image once (#5474).
# 0006: cache the unwind info and DWARF register rules of own-image pcs (#5474).
#       After an update, run the tests with -D_LIBUNWIND_FRAME_CACHE_VERIFY (each
#       cached step is checked against stepWithDwarf) and port any new
#       stepWithDwarf register handling to stepWithCachedRules or cacheRules.
# 0007: enable the getauxval/elf_aux_info hwcap checks on Linux/FreeBSD
#       aarch64 (upstream CMake defines them); without them CNTD SIGILLs
#       on CPUs without SVE.
# 0008: resume without writing TPIDR2_EL0 and SMSTOP ZA when ZA is already off.
#       Drop once LLVM does the same.
# 0009: keep the frame's info when unw_set_reg moves the IP within its function.
# eh.c throwToFirstHandler skips unwind_phase2 when the first frame with a
# personality catches: after an update, check that phase 2 still does no
# other work per frame (shadow stacks, MTE untagging in stepWithDwarf stage2).
git apply "$SCALANATIVE_FOLDER/scripts/patches/0001-libunwind-raise-exception-optnone.patch" || exit 1
git apply "$SCALANATIVE_FOLDER/scripts/patches/0002-libunwind-pauth-lr-and-apple-feature-checks.patch" || exit 1
git apply "$SCALANATIVE_FOLDER/scripts/patches/0003-libunwind-skip-lld-duplicate-no-unwind-entries.patch" || exit 1
git apply "$SCALANATIVE_FOLDER/scripts/patches/0004-libunwind-cache-apple-feature-sysctls.patch" || exit 1
git apply "$SCALANATIVE_FOLDER/scripts/patches/0005-libunwind-cache-own-image-unwind-sections.patch" || exit 1
git apply "$SCALANATIVE_FOLDER/scripts/patches/0006-libunwind-cache-own-image-frame-info.patch" || exit 1
git apply "$SCALANATIVE_FOLDER/scripts/patches/0007-libunwind-linux-hwcap-feature-checks.patch" || exit 1
git apply "$SCALANATIVE_FOLDER/scripts/patches/0008-libunwind-skip-za-disable-when-off.patch" || exit 1
git apply "$SCALANATIVE_FOLDER/scripts/patches/0009-libunwind-set-ip-same-function.patch" || exit 1

# Enable recursive globbing for zsh
setopt extended_glob

for source in $TARGET_FOLDER/**/*.(c|cpp|h|hpp|S)(.N); do
  sed -i '' '1i\
// clang-format off\
#if defined(__unix__) || defined(__unix) || defined(unix) || \\\
    (defined(__APPLE__) && defined(__MACH__))
' "$source"
  echo "#endif" >> "$source"

  sed -i '' 's|<mach-o/dyld.h>|"mach-o/dyld.h"|g' "$source"
  sed -i '' 's|<mach-o/compact_unwind_encoding.h>|"mach-o/compact_unwind_encoding.h"|g' "$source"
  sed -i '' 's|<__libunwind_config.h>|"__libunwind_config.h"|g' "$source"
  sed -i '' 's|<libunwind.h>|"libunwind.h"|g' "$source"
  sed -i '' 's|<unwind.h>|"unwind.h"|g' "$source"
  sed -i '' 's|<unwind_itanium.h>|"unwind_itanium.h"|g' "$source"
  sed -i '' 's|<unwind_arm_ehabi.h>|"unwind_arm_ehabi.h"|g' "$source"
  
done

echo "$REV" > "$TARGET_FOLDER/rev.txt"

echo "Please remove the temporary LLVM clone at $LLVM_FOLDER"
