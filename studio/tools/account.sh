#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../../build/studio"
crate=isideload-0.6.4.crate
test -f "$crate" || curl -fsSL "https://static.crates.io/crates/isideload/$crate" -o "$crate"
echo "8dfa79c8a03726544c1a5d01036a3fc2706b793d8827729a8c6eabe2ffe2de3c  $crate" | sha256sum -c -
tar -xzf "$crate"
cd isideload-0.6.4
# A native subprocess has no JVM platform verifier. Retain hostname and
# certificate validation using Mozilla roots and Apple's CA for Apple services.
cat >>Cargo.toml <<'TOML'

[dependencies.webpki-root-certs]
version = "1"
TOML
python3 - <<'PY'
from pathlib import Path
for f in ['auth/grandslam.rs','anisette/remote_v3/mod.rs']:
    p=Path('src')/f
    text=p.read_text()
    assert 'ClientBuilder::new()' in text
    roots='webpki_root_certs::TLS_SERVER_ROOT_CERTS.iter().map(|c| reqwest::Certificate::from_der(c.as_ref())).collect::<Result<Vec<_>, _>>()?'
    text=text.replace('ClientBuilder::new()', 'ClientBuilder::new().https_only(true).timeout(std::time::Duration::from_secs(60)).tls_certs_only('+roots+')')
    text=text.replace('.danger_accept_invalid_certs(debug)', '.danger_accept_invalid_certs(false)')
    p.write_text(text)
PY
cd ../../../studio/provision
cargo ndk -t arm64-v8a --platform 34 build --release "$@"
cp target/aarch64-linux-android/release/provision ../../build/studio/pack/lib/arm64-v8a/libprovision.so
