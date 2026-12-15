#!/usr/bin/env bash
set -euo pipefail
channel=check
version="2.0.0-check.$GITHUB_RUN_NUMBER"
package=dev.idev
if [[ "$GITHUB_REF" == refs/tags/v* && "$GITHUB_EVENT_NAME" != pull_request ]]; then
  version=${GITHUB_REF#refs/tags/v}
  if [[ ! "$version" =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]]; then
    echo "Expected vMAJOR.MINOR.PATCH" >&2
    exit 1
  fi
  channel=stable
  package=com.idevice.location
elif [[ "$GITHUB_REF" == refs/heads/main && "$GITHUB_EVENT_NAME" != pull_request ]]; then
  channel=nightly
  version="2.0.0-nightly.$GITHUB_RUN_NUMBER"
  package=com.idevice.location.nightly
fi
printf 'channel=%s\nversion=%s\npackage=%s\n' "$channel" "$version" "$package"
