#!/usr/bin/env bash
set -euo pipefail
export GH_REPO="$GITHUB_REPOSITORY"
if [[ "$CHANNEL" == stable ]]; then
  tag="v$VERSION"
  # Never overwrite an already published version.
  if [[ "$(gh release view "$tag" --json isDraft --jq '.isDraft' 2>/dev/null || true)" == false ]]; then
    echo "Release $tag is already public." >&2
    exit 1
  fi
  if ! gh release view "$tag" >/dev/null 2>&1; then
    gh release create "$tag" --verify-tag --draft --title "iDevTools $tag" --generate-notes
  fi
  gh release upload "$tag" "$APK" "$APK.sha256" --clobber
  gh release edit "$tag" --draft=false --latest
elif [[ "$CHANNEL" == experimental ]]; then
  [[ "$GITHUB_REF" == refs/heads/experimental/ui-files ]]
  [[ "$GITHUB_EVENT_NAME" == workflow_dispatch || "$GITHUB_EVENT_NAME" == push ]]
  [[ "$GITHUB_RUN_NUMBER" =~ ^[1-9][0-9]*$ && "$VERSION" == "2.0.0-experimental.$GITHUB_RUN_NUMBER" ]]
  [[ "$APK" == "iDevTools-$VERSION.apk" && "$GITHUB_SHA" =~ ^[a-f0-9]{40}$ ]]
  tag="experimental-$GITHUB_RUN_NUMBER"
  # Never reuse, update or delete an existing tag. API failures must also stop the release.
  count=$(gh api "repos/$GH_REPO/git/matching-refs/tags/$tag" --jq "[.[] | select(.ref == \"refs/tags/$tag\")] | length")
  [[ "$count" == 0 ]] || { echo "Tag $tag already exists or could not be checked." >&2; exit 1; }
  gh release create "$tag" "$APK" "$APK.sha256" --target "$GITHUB_SHA" \
    --prerelease --latest=false --title "iDevTools Experimental · $VERSION" \
    --notes "UI and file manager preview from $GITHUB_SHA. Separate from stable and nightly. Use copies of important files; physical-device testing is still needed."
elif [[ "$CHANNEL" == nightly ]]; then
  # Upload both files before replacing the previous nightly.
  stage="nightly-staging-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT"
  gh release create "$stage" "$APK" "$APK.sha256" --draft --prerelease --target "$GITHUB_SHA" \
    --title "iDevTools Nightly · $VERSION" \
    --notes "Test build from $GITHUB_SHA. Installs alongside stable. Includes a SHA-256 checksum."
  if gh release view nightly >/dev/null 2>&1; then
    gh release delete nightly --yes --cleanup-tag
  fi
  for delay in 1 3 6; do
    if gh release edit "$stage" --tag nightly --target "$GITHUB_SHA" --draft=false --prerelease --latest=false; then
      exit 0
    fi
    sleep "$delay"
  done
  echo "Could not publish nightly. The draft $stage contains the verified files." >&2
  exit 1
else
  exit 1
fi
