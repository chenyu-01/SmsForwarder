#!/usr/bin/env bash
# Sign outside Gradle. Only Android's signing tool needs access to the keystore.
set -euo pipefail
umask 077
root=$(dirname "$(realpath "$0")")
sdk=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
tools="$sdk/build-tools/${BUILD_TOOLS_VERSION:-33.0.1}"
keys=${SMSF_KEY_DIR:-"$HOME/.android/smsf-personal"}
export ANDROID_HOME="$sdk"
if [[ ! -s "$keys/release.p12" || ! -s "$keys/signing.pass" ]]; then
    printf 'Missing local release identity in %s. See PERSONAL.md.\n' "$keys" >&2
    exit 1
fi
if [[ -n ${GRADLE_BIN:-} ]]; then
    gradle=("$GRADLE_BIN")
else
    gradle=(bash "$root/gradlew")
fi
"${gradle[@]}" -p "$root" :app:testDebugUnitTest :app:assembleRelease "$@"
outputs="$root/app/build/outputs/apk"
files=("$outputs"/release/SmsF_*_arm64-v8a_release.apk)
if [[ ${#files[@]} != 1 || ! -f ${files[0]} ]]; then
    printf 'Expected one ARM64 release. Clean the release output directory before rebuilding.\n' >&2
    exit 1
fi
mkdir -p "$outputs/personal"
apk="$outputs/personal/SmsForwarder-Bark-arm64.apk"
"$tools/apksigner" sign --ks "$keys/release.p12" --ks-key-alias smsf \
    --ks-pass "file:$keys/signing.pass" --out "$apk" "${files[0]}"
"$tools/apksigner" verify --verbose --print-certs "$apk"
shasum -a 256 "$apk"
