#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -f "$tmp/check.jar"; rmdir "$tmp"' EXIT
kotlinc app/src/main/java/dev/idev/{FileOperation,BrowserRules,DocumentSearch}.kt \
    app/src/test/java/dev/idev/{FileActionModel,DocumentSearchModel}.kt \
    -include-runtime -d "$tmp/check.jar"
java -cp "$tmp/check.jar" dev.idev.FileActionModel
