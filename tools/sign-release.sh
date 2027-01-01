#!/usr/bin/env bash
# Run from the repository root. Pin the same signing identity on CI and local builds.
set -euo pipefail
umask 077
: "${ANDROID_HOME:?Set the Android SDK path}"
: "${1:?Supply the output APK path}"
tools="$ANDROID_HOME/build-tools/37.0.0"
if [[ -n "${CI:-}" || -n "${KEYSTORE_B64:-}" ]]; then
    : "${KEYSTORE_B64:?Missing ANDROID_KEYSTORE_BASE64}" "${STORE_PASS:?Missing ANDROID_KEYSTORE_PASSWORD}"
    : "${KEY_ALIAS:?Missing ANDROID_KEY_ALIAS}" "${KEY_PASS:?Missing ANDROID_KEY_PASSWORD}"
fi
temp="$(mktemp -d)"
trap 'rm -f "$temp"/{aligned.apk,release.p12,signed.apk,signed.apk.idsig}; rmdir "$temp"' EXIT
if [[ -n "${KEYSTORE_B64:-}" ]]; then
    printf '%s' "$KEYSTORE_B64" | base64 --decode > "$temp/release.p12"
    keystore="$temp/release.p12"
else
    keystore="$HOME/.android/goodmiles-companion/release.p12"
    KEY_ALIAS=goodmiles-companion
    STORE_PASS="$(cat "$HOME/.android/goodmiles-companion/password")"
    KEY_PASS="$STORE_PASS"
fi
export STORE_PASS KEY_PASS
"$tools/zipalign" -P 16 -f 4 app/build/outputs/apk/release/app-release-unsigned.apk "$temp/aligned.apk"
"$tools/apksigner" sign --ks "$keystore" --ks-pass env:STORE_PASS --ks-key-alias "$KEY_ALIAS" \
    --key-pass env:KEY_PASS --out "$temp/signed.apk" "$temp/aligned.apk"
actual="$("$tools/apksigner" verify --print-certs "$temp/signed.apk" | awk '/^(V[0-9.]+ Signer:|Signer #[0-9]+) certificate SHA-256 digest:/ {print $NF}' | sort -u)"
if [[ ! "$actual" =~ ^[0-9a-f]{64}$ || "$actual" != "$(cat tools/release-cert.sha256)" ]]; then
    echo "Unexpected Companion signing certificate. Publication blocked." >&2
    exit 1
fi
mv "$temp/signed.apk" "$1"
