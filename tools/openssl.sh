#!/bin/bash
# Run on Linux/WSL, using clang and an Android NDK sysroot.
set -euo pipefail
cd "$(dirname "$0")/.."
out="$PWD/work/openssl"
archive="$PWD/work/openssl-3.5.10.tar.gz"
sysroot="${1:?Pass the Android NDK sysroot directory}"
test -d "$sysroot/usr/include/android"
mkdir -p "$out"
if [ ! -s "$archive" ]; then
    curl -LfsS --retry 3 https://github.com/openssl/openssl/releases/download/openssl-3.5.10/openssl-3.5.10.tar.gz -o "$archive"
fi
echo "809c73022dfbda5dc7c6c6908cb838d59cbbace61c02f4e6b5cbf0b3c456ca03  $archive" | sha256sum -c -
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
mkdir -p "$scratch/sysroot/usr"
cp -r "$sysroot/usr/include" "$scratch/sysroot/usr/"
for arch in x86_64 aarch64; do
  abi=$arch
  if [ "$arch" = aarch64 ]; then abi=arm64-v8a; fi
  if [ -n "${2:-}" ] && [ "$2" != "$abi" ]; then continue; fi
  mkdir "$scratch/$arch"
  cd "$scratch/$arch"
  tar xzf "$archive" --strip-components 1
  CC=clang AR=llvm-ar RANLIB=llvm-ranlib \
    ./Configure "linux-$arch" --prefix=/usr --libdir=lib no-shared no-tests no-apps no-docs no-module no-engine no-dso \
    -fPIC -Os --target="$arch-linux-android26" --sysroot="$scratch/sysroot"
  make -j"${DE_JOBS:-8}" build_libs
  mkdir -p "$out/$abi/lib"
  cp -r include "$out/$abi/"
  cp libssl.a libcrypto.a "$out/$abi/lib/"
  cp LICENSE.txt "$out/LICENSE.txt"
done
