#!/bin/bash
set -eu
cd "$(dirname "$0")/../../build/studio/ipatool"
tests=../../../studio/tools/storetests
cp "$tests/download_test.go" androidstore/
cp "$tests/reset_test.go" internal/store/emulator/android_reset_test.go
cp "$tests/catalog_test.go" pkg/appstore/android_catalog_test.go
go generate ./pkg/http ./pkg/keychain ./pkg/util/machine ./pkg/util/operatingsystem
go test ./androidstore ./pkg/appstore ./internal/store/emulator -run 'Test(LicensePolicy|ExplicitPrice|DelegateReset704)$' -count=1
