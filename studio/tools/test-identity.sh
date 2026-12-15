#!/bin/bash
# Generates a local fixture only. It cannot authorize installation on iOS.
set -euo pipefail
umask 077
dir=$(mktemp -d)
echo "Fixture directory: $dir"
cd "$dir"
openssl req -new -x509 -newkey rsa:2048 -nodes -keyout ca.key -out ca.pem -days 3 -subj '/CN=Local Testing CA'
openssl req -new -newkey rsa:2048 -nodes -keyout leaf.key -out leaf.csr -subj '/CN=Local Studio Test/OU=TESTONLY01'
openssl x509 -req -in leaf.csr -CA ca.pem -CAkey ca.key -CAcreateserial -out leaf.pem -days 2
openssl pkcs12 -export -out test.p12 -inkey leaf.key -in leaf.pem -certfile ca.pem -passout pass:studio-test
openssl x509 -in leaf.pem -outform DER -out leaf.der
python3 - <<'PY'
import plistlib,datetime,uuid
team="TESTONLY01"
plistlib.dump(dict(Name='Local verification fixture',TeamIdentifier=[team],ApplicationIdentifierPrefix=[team],UUID=str(uuid.uuid4()),DeveloperCertificates=[open('leaf.der','rb').read()],ProvisionedDevices=['LOCALTEST'],ExpirationDate=datetime.datetime.now()+datetime.timedelta(days=1),Entitlements={'application-identifier':team+'.dev.idev.Pocket','com.apple.developer.team-identifier':team,'get-task-allow':True}),open('profile.plist','wb'))
PY
openssl cms -sign -binary -in profile.plist -signer ca.pem -inkey ca.key -nodetach -outform DER -out test.mobileprovision
