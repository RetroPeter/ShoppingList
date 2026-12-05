#!/bin/sh
# Sign release APKs with the persistent developer key supplied by GitHub Actions secrets.
# --check validates required variables before the release job modifies tags.
set -eu

: "${ANDROID_KEYSTORE_BASE64:?Set the base64-encoded release keystore as a GitHub Actions secret}"
: "${ANDROID_KEYSTORE_PASSWORD:?Set the release keystore password as a GitHub Actions secret}"
: "${ANDROID_KEY_ALIAS:?Set the release key alias as a GitHub Actions secret}"
: "${ANDROID_KEY_PASSWORD:?Set the release key password as a GitHub Actions secret}"

umask 077
SIGNING_DIR=$(mktemp -d "${TMPDIR:-/tmp}/.apk-signing.XXXXXX")
trap 'rm -rf "$SIGNING_DIR"' EXIT
trap 'exit 1' HUP INT TERM
printf '%s' "$ANDROID_KEYSTORE_BASE64" | base64 --decode > "$SIGNING_DIR/keystore.jks"
test -s "$SIGNING_DIR/keystore.jks"

if [ "$#" -eq 1 ] && [ "$1" = "--check" ]; then
    exit 0
fi
if [ "$#" -ne 2 ]; then
    echo "Usage: sh ci/sign-apk.sh <unsigned.apk> <signed.apk> | --check" >&2
    exit 1
fi

BUILD_TOOLS="${ANDROID_HOME:?}/build-tools/${ANDROID_BUILD_TOOLS_VERSION:-37.0.0}"
# Align before signing: modifying the APK afterwards invalidates its signature.
"$BUILD_TOOLS/zipalign" -P 16 -f 4 "$1" "$SIGNING_DIR/aligned.apk"
"$BUILD_TOOLS/apksigner" sign \
    --ks "$SIGNING_DIR/keystore.jks" \
    --ks-key-alias "$ANDROID_KEY_ALIAS" \
    --ks-pass env:ANDROID_KEYSTORE_PASSWORD \
    --key-pass env:ANDROID_KEY_PASSWORD \
    --v4-signing-enabled false \
    --out "$2" "$SIGNING_DIR/aligned.apk"
"$BUILD_TOOLS/apksigner" verify --verbose --print-certs "$2"
