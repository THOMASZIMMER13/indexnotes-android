#!/bin/bash
# Makes the two APKs that ApkSignatureTest reads, without code:
#   rotated.apk   signed with a first key, then with a second one that replaces it, like JellyAccess
#   unsigned.apk  the same, not signed
# The keys are made here, used once and erased: no real key is involved, and none is kept. The
# fingerprints it prints go into ApkSignatureTest.
# Usage: ANDROID_HOME=… make-signature-apks.sh
set -eu
out="$(cd "$(dirname "$0")/../.." && pwd)/app/src/androidTestGoogle/assets"
tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 | sort -V | tail -1)
jar=$(find "$ANDROID_HOME/platforms" -mindepth 1 -maxdepth 1 | sort -V | tail -1)/android.jar
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$out"

cat > "$work/AndroidManifest.xml" <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="fr.tzimmer.indexnotes.essai"
    android:versionCode="7" android:versionName="1.0">
    <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="34" />
    <application android:hasCode="false" />
</manifest>
XML
"$tools/aapt2" link -I "$jar" --manifest "$work/AndroidManifest.xml" -o "$work/raw.apk"
"$tools/zipalign" -f 4 "$work/raw.apk" "$out/unsigned.apk"

PASS=$(head -c 24 /dev/urandom | base64)
export PASS
for key in first second; do
  keytool -genkeypair -keystore "$work/$key.p12" -storetype PKCS12 -storepass:env PASS -alias "$key" \
    -keyalg RSA -keysize 2048 -validity 36500 -dname "CN=IndexNotes test $key key" 2> /dev/null
  echo "$key: $(keytool -exportcert -keystore "$work/$key.p12" -storepass:env PASS -alias "$key" 2> /dev/null | sha256sum | cut -d' ' -f1)"
done
"$tools/apksigner" rotate --out "$work/lineage" \
  --old-signer --ks "$work/first.p12" --ks-pass env:PASS \
  --new-signer --ks "$work/second.p12" --ks-pass env:PASS
# without the last option, apksigner keeps the second key for Android 13 and later: Android 9
# would rightly see the first one
"$tools/apksigner" sign --out "$out/rotated.apk" --lineage "$work/lineage" \
  --ks "$work/first.p12" --ks-pass env:PASS --next-signer --ks "$work/second.p12" --ks-pass env:PASS \
  --min-sdk-version 28 --rotation-min-sdk-version 28 "$out/unsigned.apk"
rm -f "$out/rotated.apk.idsig"
"$tools/apksigner" verify --min-sdk-version 28 "$out/rotated.apk"
