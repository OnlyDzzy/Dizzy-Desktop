#!/usr/bin/env bash
# Run from the repository root with the same NDK as the compositor.
set -euo pipefail
out="$PWD/app/src/main/jniLibs/arm64-v8a/libfoxproot.so"
src="$PWD/native/firefox"
mkdir -p .tooling
work=$(mktemp -d "$PWD/.tooling/foxproot.XXXXXX")
cd "$work"
git clone https://github.com/termux/proot.git source
git -C source checkout --detach 313522956f1b189a231ae26e06b345c323eb8f44
git -C source apply "$src/proot.patch"
for name in libtalloc libtalloc-static; do
    curl -fsSL "https://packages.termux.dev/apt/termux-main/pool/main/libt/$name/${name}_2.6.0_aarch64.deb" -o "$name.deb"
done
shasum -a 256 -c <<'HASH'
9e1a28ccd53d96cf3f45ee51275f006f642cada4ee551dc38a1a96d4978d753d  libtalloc.deb
3d1af2fd5dfa546ac9a310dbb4ca631eaa7ef219b3fae1eeea045e5cd4654daf  libtalloc-static.deb
HASH
for file in *.deb; do tar xOf "$file" 'data.tar.*' | tar xf -; done
"$DIZZY_ANDROID_LINKER" -c "$src/compat.c" -o compat.o
export PATH="$(dirname "$DIZZY_ANDROID_LINKER"):$PATH"
cd source/src
make -j6 CC=aarch64-linux-android30-clang PROOT_UNBUNDLE_LOADER=/tmp CFLAGS='-O2 -I../../data/data/com.termux/files/usr/include -Wno-error=implicit-function-declaration -Wno-error=incompatible-function-pointer-types -DPROOT_UNBUNDLE_LOADER=\"/tmp\"' LDFLAGS="../../compat.o ../../data/data/com.termux/files/usr/lib/libtalloc.a -Wl,-z,max-page-size=16384" >../../make.log 2>&1 || { grep -E 'error:|Error |not found' ../../make.log | head; exit 1; }
cp proot "$out"
