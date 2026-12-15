"""Verify the disposable fixture's CMS signature and executable page hashes."""
import hashlib
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import zipfile

with zipfile.ZipFile(sys.argv[1]) as ipa:
    assert ipa.testzip() is None
    info = ipa.getinfo("Payload/Pocket.app/Pocket")
    assert info.external_attr >> 16 & 0o111
    binary = ipa.read(info)
    profile = ipa.read("Payload/Pocket.app/embedded.mobileprovision")
    assert profile == Path(sys.argv[2]).read_bytes()
assert binary.startswith(bytes.fromhex("cffaedfe0c000001"))
pos = 32
for _ in range(struct.unpack_from("<I", binary, 16)[0]):
    command, size = struct.unpack_from("<II", binary, pos)
    if command == 29:
        signature = binary[struct.unpack_from("<I", binary, pos + 8)[0]:]
    pos += size
blobs = {}
for i in range(struct.unpack_from(">I", signature, 8)[0]):
    kind, start = struct.unpack_from(">II", signature, 12 + i * 8)
    size = struct.unpack_from(">I", signature, start + 4)[0]
    blobs[kind] = signature[start:start + size]
for kind in (0, 0x1000):
    if kind not in blobs:
        continue
    cd = blobs[kind]
    offset, _, _, slots, limit = struct.unpack_from(">5I", cd, 16)
    width, algorithm, _, exp = cd[36:40]
    page = 1 << exp
    assert (limit + page - 1) // page == slots
    for i in range(slots):
        chunk = binary[i*page:min(limit, (i+1)*page)]
        digest = {1:hashlib.sha1, 2:hashlib.sha256}[algorithm](chunk).digest()
        assert cd[offset+i*width:offset+(i+1)*width] == digest
with tempfile.TemporaryDirectory() as work:
    Path(work, 'cd').write_bytes(blobs[0])
    Path(work, 'cms').write_bytes(blobs[0x10000][8:])
    # The fixture CA is deliberately not an Apple-trusted certificate.
    subprocess.run(['openssl','cms','-verify','-binary','-inform','DER','-content','cd',
                    '-in','cms','-noverify','-out','/dev/null'], cwd=work, check=True)
