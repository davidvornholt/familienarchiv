#!/usr/bin/env bash
# Builds the app signed with its permanent key, which a TV needs to accept an
# update over an installed copy. Writes build/familienarchiv.apk.
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
keys=$(mktemp -d "${XDG_RUNTIME_DIR:-/dev/shm}/familienarchiv.XXXXXX")
trap 'rm -rf "$keys"' EXIT
sops decrypt --extract '["android_signing"]["keystore"]' secrets/signing.yaml | base64 --decode > "$keys/release.p12"
FAMILIENARCHIV_KEYSTORE_PASSWORD=$(sops decrypt --extract '["android_signing"]["password"]' secrets/signing.yaml)
export FAMILIENARCHIV_KEYSTORE_PASSWORD FAMILIENARCHIV_KEYSTORE="$keys/release.p12"
# The configuration cache would write the password to disk.
./gradlew -q :app:assembleRelease --no-configuration-cache --no-daemon
mkdir -p build
install -m 644 app/build/outputs/apk/release/app-release.apk build/familienarchiv.apk
"$ANDROID_HOME"/build-tools/*/apksigner verify --print-certs build/familienarchiv.apk | grep SHA-256
