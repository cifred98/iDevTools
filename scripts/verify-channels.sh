#!/usr/bin/env bash
# Exercise channel selection and publication guards locally. No network or signing keys.
set -euo pipefail
cd "$(dirname "$0")/.."
export GITHUB_RUN_NUMBER=314 GITHUB_REPOSITORY=example/example
export GITHUB_SHA=0123456789abcdef0123456789abcdef01234567
branch=refs/heads/experimental/ui-files
unset GITHUB_HEAD_REF GITHUB_BASE_REF
channel() {
    local actual
    actual=$(GITHUB_EVENT_NAME="$1" GITHUB_REF="$2" bash .github/scripts/version.sh)
    [[ "$actual" == "$(printf 'channel=%s\nversion=%s\npackage=%s' "$3" "$4" "$5")" ]] ||
        { echo "Unexpected channel: $actual" >&2; exit 1; }
}
for event in push workflow_dispatch; do
    channel "$event" refs/heads/main nightly 2.0.0-nightly.314 com.idevice.location.nightly
    channel "$event" refs/heads/experimental/other check 2.0.0-check.314 dev.idev
done
channel workflow_dispatch "$branch" experimental 2.0.0-experimental.314 com.idevice.location.experimental
channel pull_request refs/pull/42/merge check 2.0.0-check.314 dev.idev
blocked_channel() {
    if env "$@" bash .github/scripts/version.sh >/dev/null 2>&1; then
        echo "Experimental channel should be blocked: $*" >&2; exit 1
    fi
}
blocked_channel GITHUB_EVENT_NAME=push GITHUB_REF="$branch"
blocked_channel GITHUB_EVENT_NAME=pull_request GITHUB_REF="refs/pull/42/merge" GITHUB_HEAD_REF=experimental/ui-files
blocked_channel GITHUB_EVENT_NAME=pull_request GITHUB_REF="refs/pull/42/merge" GITHUB_BASE_REF=experimental/ui-files
channel push refs/tags/v2.1.3 stable 2.1.3 com.idevice.location
channel push refs/tags/experimental-314 check 2.0.0-check.314 dev.idev
channel push refs/tags/nightly check 2.0.0-check.314 dev.idev
if GITHUB_EVENT_NAME=push GITHUB_REF=refs/tags/v2.1.3-experimental bash .github/scripts/version.sh 2>/dev/null; then
    echo "Experimental version accepted as stable" >&2; exit 1
fi

export CHANNEL=experimental VERSION=2.0.0-experimental.314 GITHUB_REF="$branch" GITHUB_EVENT_NAME=workflow_dispatch
export APK="iDevTools-$VERSION.apk"
gh() {
    if [[ "$1" == api ]]; then
        [[ "$2" == repos/example/example/git/matching-refs/tags/experimental-314 ]] || return 1
        [[ "${EXISTING:-0}" != error ]] || return 1
        echo "${EXISTING:-0}"
    elif [[ "$1" == release && "$2" == create ]]; then
        [[ "$3" == experimental-314 && "$4" == "$APK" && "$5" == "$APK.sha256" ]] || return 1
        [[ "$*" == *"--target $GITHUB_SHA --prerelease --latest=false"* ]] || return 1
        echo published
    else
        return 1
    fi
}
export -f gh
[[ "$(bash .github/scripts/publish.sh)" == published ]]
for bad in GITHUB_REF=refs/heads/main GITHUB_REF=refs/tags/nightly GITHUB_EVENT_NAME=pull_request GITHUB_EVENT_NAME=push \
    VERSION=2.0.0-nightly.314 APK=iDevTools-nightly.apk EXISTING=1 EXISTING=error; do
    if env "$bad" bash .github/scripts/publish.sh 2>/dev/null; then
        echo "Publication should be blocked: $bad" >&2; exit 1
    fi
done
echo 'Channel selection and experimental publication guards passed.'
