#!/bin/bash
# Builds the optional ARM64 tools. No Xcode archive or credential is packaged.
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK directory}"
export ANDROID_NDK_HOME=${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}
mkdir -p build/studio
cd build/studio
while read -r hash path; do
    file=$(basename "$path")
    file=${file%%_*}.deb
    if [[ ! -f $file ]]; then
        curl --fail --location --retry 2 "https://packages.termux.dev/apt/termux-main/$path" -o "$file"
    fi
    echo "$hash  $file" |sha256sum -c -
    dpkg-deb -x "$file" root
done < ../../studio/tools/packages.lock
commit=9299685bab7ef99827e06e5dfda93af747386590
if [[ ! -d signer ]]; then
    git init signer
    git -C signer fetch --depth 1 https://github.com/zhlynn/zsign.git "$commit"
    git -C signer checkout --detach "$commit"
fi
test "$(git -C signer rev-parse HEAD)" = "$commit"
python3 ../../studio/tools/stage.py
bash ../../studio/tools/signer.sh
bash ../../studio/tools/unpack.sh
abi=pack/lib/arm64-v8a
mkdir -p "$abi" pack/assets/licenses
cp stage/bin/swift-frontend "$abi/libswift-frontend.so"
cp stage/bin/ld64.lld "$abi/liblld.so"
cp stage/lib/*.so libzsign.so libunpack.so "$abi/"
for f in stage/lib/*.so.*; do
    name=$(basename "$f")
    cp "$f" "$abi/${name/.so./_}.so"
done
cp -a root/data/data/com.termux/files/usr/lib/swift/{shims,apinotes} pack/assets/
cp ../../studio/tools/zsign-LICENSE pack/assets/licenses/
for f in root/data/data/com.termux/files/usr/share/doc/*/copyright*; do
    [[ -f "$f" ]] || continue
    cp "$f" "pack/assets/licenses/$(basename "$(dirname "$f")")-$(basename "$f").txt"
done
bash ../../studio/tools/account.sh --locked
bash ../../studio/tools/store.sh
