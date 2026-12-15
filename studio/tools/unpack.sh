#!/bin/bash
set -eu
prefix="$PWD/root/data/data/com.termux/files/usr"
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android34-clang++" \
    -std=c++17 -O3 -static-libstdc++ -s -Wl,-z,max-page-size=16384 -I"$prefix/include" \
    ../../studio/tools/unpack.cpp "$prefix/lib/liblzma.a" -o libunpack.so
