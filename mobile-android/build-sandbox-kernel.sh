#!/bin/sh
# Run in a new directory containing linux-6.8.12.tar.xz, using Alpine x86_64 v3.22.
set -eu
echo "19b31956d229b5b9ca5671fa1c74320179682a3d8d00fc86794114b21da86039  linux-6.8.12.tar.xz" | sha256sum -c -
if [ -e linux-6.8.12 ]; then echo "Use a clean directory" >&2; exit 1; fi
tar xf linux-6.8.12.tar.xz
cp "$(dirname "$0")/linux-6.8.12.config" linux-6.8.12/.config
export TZ=UTC ARCH=i386 KBUILD_BUILD_TIMESTAMP='2024-05-30 00:00:00'
export KBUILD_BUILD_USER=aia KBUILD_BUILD_HOST=builder KBUILD_BUILD_VERSION=1 LC_ALL=C
cd linux-6.8.12
make olddefconfig
make -j4 bzImage
cp arch/x86/boot/bzImage ../kernel.bin
cd ..
echo "8f7ff17222fafb85f3926932d1f1aad578dbb614d095b5f168e485e9f64d6489  kernel.bin" | sha256sum -c -
