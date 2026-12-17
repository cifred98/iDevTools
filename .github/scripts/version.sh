#!/usr/bin/env bash
set -euo pipefail
experimental_branch=experimental/ui-files
if [[ "$GITHUB_REF" == "refs/heads/$experimental_branch" && "$GITHUB_EVENT_NAME" != workflow_dispatch ]] ||
   [[ "$GITHUB_EVENT_NAME" == pull_request &&
      ("${GITHUB_HEAD_REF:-}" == "$experimental_branch" || "${GITHUB_BASE_REF:-}" == "$experimental_branch") ]]; then
  echo "Experimental builds require a manual workflow dispatch." >&2
  exit 1
fi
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
elif [[ "$GITHUB_REF" == "refs/heads/$experimental_branch" && "$GITHUB_EVENT_NAME" == workflow_dispatch ]]; then
  channel=experimental
  version="2.0.0-experimental.$GITHUB_RUN_NUMBER"
  package=com.idevice.location.experimental
fi
printf 'channel=%s\nversion=%s\npackage=%s\n' "$channel" "$version" "$package"
