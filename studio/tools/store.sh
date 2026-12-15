#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../../build/studio"
commit=c06da8805a2093484781bdcf39d9995a6362b530
if [[ ! -d ipatool ]]; then
 git init ipatool
 git -C ipatool fetch --depth 1 https://github.com/majd/ipatool.git "$commit"
 git -C ipatool checkout --detach "$commit"
fi
test "$(git -C ipatool rev-parse HEAD)" = "$commit"
cp root/data/data/com.termux/files/usr/lib/libunicorn.so pack/lib/arm64-v8a/
cp root/data/data/com.termux/files/usr/share/doc/unicorn/copyright pack/assets/licenses/unicorn.txt
cp ipatool/LICENSE pack/assets/licenses/ipatool.txt
cd ipatool
mkdir -p androidstore
python3 ../../../studio/tools/patch-store.py
cp ../../../studio/tools/store.go androidstore/main.go
# Use the packaged Android runtime rather than a desktop download.
file=internal/sap/unicorn/cache_runtime.go
git show "HEAD:$file" | sed '/^func cachedRuntimePaths(ctx context.Context).*{/a\    if runtime.GOOS == "android" { return runtimePaths{library:"libunicorn.so"}, nil }
' > "$file"
export CC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android34-clang"
GOOS=android GOARCH=arm64 CGO_ENABLED=1 go build -mod=readonly -trimpath -ldflags="-s -w" -o ../pack/lib/arm64-v8a/libipastore.so ./androidstore
