#!/usr/bin/env bash
# Requires GitHub CLI authenticated for the Companion repository with Actions secrets read/write.
set -euo pipefail
repo=thawee/goodmiles-companion
dir="$HOME/.android/goodmiles-companion"
export STORE_PASS="$(cat "$dir/password")"
fingerprint="$(keytool -exportcert -keystore "$dir/release.p12" -storepass:env STORE_PASS \
    -alias goodmiles-companion | shasum -a 256 | cut -d ' ' -f1)"
[[ "$fingerprint" == "$(cat tools/release-cert.sha256)" ]] || { echo 'Certificate mismatch' >&2; exit 1; }
existing="$(gh secret list --repo "$repo" --json name --jq '.[].name')"
if grep -Eq '^ANDROID_(KEYSTORE_BASE64|KEYSTORE_PASSWORD|KEY_ALIAS|KEY_PASSWORD)$' <<< "$existing"; then
    echo 'Signing secrets already exist. Check the repository before replacing any values.' >&2
    exit 1
fi
base64 < "$dir/release.p12" | tr -d '\n' | gh secret set ANDROID_KEYSTORE_BASE64 --repo "$repo"
printf '%s' "$STORE_PASS" | gh secret set ANDROID_KEYSTORE_PASSWORD --repo "$repo"
printf '%s' goodmiles-companion | gh secret set ANDROID_KEY_ALIAS --repo "$repo"
printf '%s' "$STORE_PASS" | gh secret set ANDROID_KEY_PASSWORD --repo "$repo"
