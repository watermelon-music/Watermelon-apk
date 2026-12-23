#!/usr/bin/env bash
# Signs an APK with Watermelon's private key.
#   scripts/sign-apk.sh app-release.apk [signed.apk]
#
# Releases up to v1.0.61 were signed with app/debug.keystore, which is public. The private key took
# over from it (Android key rotation), and app/signing-lineage.bin is the signed proof:
#   Android 13+    uses the private key, and refuses updates signed only with the old key.
#   Android 8-12   can't use rotation reliably, so it keeps checking the old key.
# That is why the old key must stay in the repo and still sign too.
#
# Needs: ANDROID_HOME, RELEASE_KEYSTORE (path), RELEASE_KEYSTORE_PASSWORD.
set -euo pipefail

in="$1"; out="${2:-$1}"
app="$(cd "$(dirname "$0")/../app" && pwd)"
: "${RELEASE_KEYSTORE:?is not set}" "${RELEASE_KEYSTORE_PASSWORD:?is not set}"
[ -s "$RELEASE_KEYSTORE" ] || { echo "Keystore not found: $RELEASE_KEYSTORE" >&2; exit 1; }
export RELEASE_KEYSTORE_PASSWORD OLD_PASSWORD=android

# The certificate every release must carry on Android 13+.
expected=ad60a165f426967031b17e2a6b3d7ce2dc16a4771df6f7e93b1e32db75e4f5a3

tools="$(ls -d "$ANDROID_HOME"/build-tools/[0-9]*.[0-9]*.[0-9]* | grep -v -- '-rc' | sort -V | tail -1)"
apksigner() { java -jar "$tools/lib/apksigner.jar" "$@"; }

apksigner sign --out "$out.signed" \
  --lineage "$app/signing-lineage.bin" --rotation-min-sdk-version 33 \
  --ks "$app/debug.keystore" --ks-key-alias androiddebugkey --ks-pass env:OLD_PASSWORD \
  --next-signer --ks "$RELEASE_KEYSTORE" --ks-key-alias watermelon --ks-pass env:RELEASE_KEYSTORE_PASSWORD \
  "$in"

certs="$(apksigner verify --min-sdk-version 33 --print-certs "$out.signed")"
if ! grep -q "$expected" <<<"$certs"; then
  rm -f "$out.signed"
  echo "The APK does not carry the private key's certificate." >&2
  exit 1
fi
mv -f "$out.signed" "$out"
rm -f "$out.signed.idsig"
echo "Signed: $out"
