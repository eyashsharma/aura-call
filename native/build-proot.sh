#!/usr/bin/env bash
# Builds a static arm64 proot (Termux fork) against musl.
#
# Usage: build-proot.sh MUSL_SYSROOT OUT_DIR
#   MUSL_SYSROOT  root of an unpacked arm64 musl-dev package, for example
#                 musl-dev_1.2.4-2_arm64.deb from ports.ubuntu.com, opened with dpkg -x
#   OUT_DIR       receives "proot" and "loader"
#
# The sources are in native/sources: https://github.com/termux/proot at commit
# 313522956f1b189a231ae26e06b345c323eb8f44, and talloc 2.4.2.
#
# Needs: clang, lld, llvm, gawk, gcc-aarch64-linux-gnu (libgcc only),
#        linux-libc-dev-arm64-cross (kernel headers).
set -euo pipefail
sysroot=$(realpath "$1"); mkdir -p "$2"; out=$(realpath "$2")
sources="$(cd "$(dirname "$0")" && pwd)/sources"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir "$work/from"
for name in "$sources"/*.tar.gz; do tar xzf "$name" -C "$work/from"; done
proot_src="$work/from/proot"; talloc_src="$work/from/talloc"

musl_lib="$sysroot/usr/lib/aarch64-linux-musl"
musl_inc="$sysroot/usr/include/aarch64-linux-musl"
libgcc=$(ls /usr/lib/gcc-cross/aarch64-linux-gnu/*/libgcc.a | head -1)

# Kernel headers live next to the glibc ones, so expose only the kernel ones.
mkdir -p "$work/kernel"
for d in linux asm asm-generic; do
  ln -s "/usr/aarch64-linux-gnu/include/$d" "$work/kernel/$d"
done
# musl has no sys/queue.h. The glibc copy is a self-contained set of macros.
mkdir -p "$work/kernel/sys"
ln -s /usr/aarch64-linux-gnu/include/sys/queue.h "$work/kernel/sys/queue.h"

cat > "$work/cc" <<CC
#!/usr/bin/env bash
link=1; nostd=0
for a in "\$@"; do
  case "\$a" in -c|-E|-S) link=0;; -nostdlib) nostd=1;; esac
done
base=(clang --target=aarch64-linux-musl -nostdinc
      -isystem "\$(clang -print-resource-dir)/include"
      -ffile-prefix-map=$work/= -isystem "$musl_inc" -isystem "$work/kernel" -Qunused-arguments)
if [ \$link = 0 ]; then exec "\${base[@]}" "\$@"; fi
if [ \$nostd = 1 ]; then exec "\${base[@]}" -fuse-ld=lld "\$@"; fi
exec "\${base[@]}" -fuse-ld=lld -static -nostdlib "$musl_lib/crt1.o" "$musl_lib/crti.o" \
  "\$@" -Wl,--start-group "$musl_lib/libc.a" "$libgcc" -Wl,--end-group "$musl_lib/crtn.o"
CC
chmod +x "$work/cc"

# talloc: one C file is all proot needs.
mkdir -p "$work/talloc"
cat > "$work/talloc/replace.h" <<'H'
#include <errno.h>
#include <limits.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/auxv.h>
#include <sys/types.h>
#include <unistd.h>
#define MIN(a,b) ((a)<(b)?(a):(b))
#define TALLOC_BUILD_VERSION_MAJOR 2
#define TALLOC_BUILD_VERSION_MINOR 4
#define TALLOC_BUILD_VERSION_RELEASE 2
#define _PUBLIC_
#define HAVE_VA_COPY 1
#define HAVE_CONSTRUCTOR_ATTRIBUTE 1
#define HAVE_INTPTR_T 1
H
cp "$talloc_src/talloc.c" "$talloc_src/talloc.h" "$work/talloc/"
"$work/cc" -O2 -I"$work/talloc" -c "$work/talloc/talloc.c" -o "$work/talloc/talloc.o"
llvm-ar rcs "$work/talloc/libtalloc.a" "$work/talloc/talloc.o"

cp -r "$proot_src/src" "$work/src"
# One change to proot: programs inside it end together with proot, even when
# Android kills proot itself. Otherwise Claude Code could be left running.
sed -i 's/^\(\t*\)PTRACE_O_TRACEEXIT);/\1PTRACE_O_TRACEEXIT\t|\n\1PTRACE_O_EXITKILL);/' "$work/src/tracee/event.c"
grep -q 'PTRACE_O_EXITKILL);' "$work/src/tracee/event.c"
version=313522956f1b
# Small gaps between musl and the headers proot is normally built with.
cat > "$work/compat.h" <<'H'
#ifndef __ASSEMBLER__
#include <linux/stat.h>
#include <errno.h>
#ifndef PTRACE_O_EXITKILL
#define PTRACE_O_EXITKILL 0x00100000
#endif
#ifndef MSG_COPY
#define MSG_COPY 040000
#endif
#ifndef TEMP_FAILURE_RETRY
#define TEMP_FAILURE_RETRY(e) \
  ({ __typeof__(e) r_; do { r_ = (e); } while (r_ == -1 && errno == EINTR); r_; })
#endif
#endif
H
echo "#define VERSION \"$version\"" >> "$work/compat.h"
CPPFLAGS="-D_LARGEFILE64_SOURCE -include $work/compat.h -Wno-macro-redefined -I$work/talloc -DARG_MAX=131072" \
LDFLAGS="-L$work/talloc" \
make -C "$work/src" -j"$(nproc)" \
  CC="$work/cc" LD="$work/cc" STRIP=llvm-strip \
  OBJCOPY=aarch64-linux-gnu-objcopy OBJDUMP=aarch64-linux-gnu-objdump \
  PROOT_UNBUNDLE_LOADER=/nonexistent proot
llvm-strip "$work/src/proot" -o "$out/proot"
llvm-strip "$work/src/loader/loader" -o "$out/loader"
file "$out/proot" "$out/loader"
