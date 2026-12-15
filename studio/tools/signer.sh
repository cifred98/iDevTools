#!/bin/bash
set -euo pipefail
# Run in build/studio, using the pinned zsign source and Termux OpenSSL.
bin="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
prefix="$PWD/root/data/data/com.termux/files/usr"
export CC="$bin/aarch64-linux-android34-clang"
export CXX="$CC++"
mkdir -p signer-out
cd signer-out
python3 - <<'PY'
from pathlib import Path
src=Path('../signer/src/zsign.cpp').read_text()
assert 'strPassword = optarg;' in src
Path('main.cpp').write_text('#include <iostream>\n'+src.replace('strPassword = optarg;', 'if (!std::getline(std::cin, strPassword)) return 1;'))
engine=Path('../signer/src/openssl.cpp').read_text()
guard=Path('../../../studio/tools/identity.inc').read_text()
needle='if (!GetCertSubjectCN(x509Cert, m_strSubjectCN))'
assert engine.count(needle)==1
Path('openssl.cpp').write_text(engine.replace(needle,guard+needle))
PY
s=../signer/src
flags=(-I"$s" -I"$s/common" -I"$s/third-party/zlib" -I"$prefix/include" -O2 -Wno-deprecated-declarations -Wno-unused-result)
"$CC" "${flags[@]}" -c "$s"/third-party/zlib/*.c "$s"/third-party/minizip/{ioapi,zip,unzip}.c
"$CXX" "${flags[@]}" -std=c++17 -c main.cpp openssl.cpp "$s"/{archo,bundle,certcheck,macho,metadata,signing}.cpp "$s"/common/*.cpp
"$CXX" -Wl,-z,max-page-size=16384 -static-libstdc++ -s *.o "$prefix"/lib/{libssl,libcrypto}.a -lz -ldl -o ../libzsign.so
