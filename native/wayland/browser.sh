#!/usr/bin/env bash
set -euo pipefail
out="$1"
mkdir -p "$out"
cd "$out"
stage=$(mktemp -d ./stage.XXXXXXXX)
trap 'rm -rf "$stage"' EXIT
package() {
    curl -fsSL --retry 3 "https://deb.debian.org/debian/pool/main/${1}_arm64.deb" -o "$stage/package.deb"
    echo "$2  $stage/package.deb" | shasum -a 256 -c -
    ar p "$stage/package.deb" data.tar.xz | tar -xJf - -C "$stage"
    cp "$stage/usr/share/doc/$3/copyright" "$3.copyright"
}
package l/links2/links_2.29-2+b3 b0d3ad5366c32a195671cb5bc3ddec41b2fc846bb7da6318ce199616a8756c1a links
package b/brotli/libbrotli1_1.1.0-2+deb13u1 a8caceeddd3a407888234ef488e0a773299e05fac703c8695166a0a9bc86587f libbrotli1
package g/gpm/libgpm2_1.20.7-11+b2 98772e064654b12f74175ab8c0cb80d77c04aeff82eb0c197076a76825d8d286 libgpm2
package l/lzlib/liblz1_1.15-3 ba5706c7fecd07eadeb7d715f2a4cbcd2dbe42a3983dfafc78eff759359ea4a3 liblz1
cp "$stage/usr/bin/links" .
cp -L "$stage"/usr/lib/aarch64-linux-gnu/{libbrotlidec.so.1,libbrotlicommon.so.1,libgpm.so.2,liblz.so.1} .
