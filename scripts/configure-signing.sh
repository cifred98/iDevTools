#!/usr/bin/env bash
# Run locally from a trusted checkout. Never put passwords in command arguments.
set -euo pipefail
umask 077
repo=${1:?Usage: scripts/configure-signing.sh OWNER/REPO}
command -v gh >/dev/null || { echo "Install GitHub CLI and run gh auth login." >&2; exit 1; }
gh auth status --hostname github.com >/dev/null
gh repo view "$repo" --json nameWithOwner -q .nameWithOwner
read -r -p "Path to existing Android keystore (Enter to generate a NEW signing key): " key
if [[ -z "$key" ]]; then
  key="$HOME/.android/idevtools-release.p12"
  mkdir -p "$HOME/.android"
  [[ ! -e "$key" ]] || { echo "Key already exists at $key. Enter this path to use it." >&2; exit 1; }
  alias_name=idevtools
  keytool -genkeypair -storetype PKCS12 -keystore "$key" -alias "$alias_name" \
    -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=iDevTools"
  echo "Back up $key and its password securely."
else
  read -r -p "Key alias: " alias_name
fi
read -r -s -p "Keystore password: " store_pass
echo
read -r -s -p "Key password (Enter if identical): " key_pass
echo
key_pass=${key_pass:-$store_pass}
[[ -n "$store_pass" && -n "$alias_name" && -s "$key" ]]
STORE_PASS=$store_pass KEY_PASS=$key_pass keytool -certreq -keystore "$key" -alias "$alias_name" \
  -storepass:env STORE_PASS -keypass:env KEY_PASS >/dev/null
read -r -p "Set or replace the four Actions signing secrets on $repo? Type yes: " answer
[[ "$answer" == yes ]] || exit 1
printf '%s' "$alias_name" | gh secret set KEY_ALIAS --repo "$repo"
printf '%s' "$store_pass" | gh secret set KEYSTORE_PASSWORD --repo "$repo"
printf '%s' "$key_pass" | gh secret set KEY_PASSWORD --repo "$repo"
base64 < "$key" | tr -d '\n' | gh secret set SIGNING_KEYSTORE_BASE64 --repo "$repo"
echo "Signing configured. Run Build and release iDevTools on main."
