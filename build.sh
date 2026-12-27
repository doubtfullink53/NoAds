#!/bin/bash
# Builds NoAds.apk without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner
set -euo pipefail
cd "$(dirname "$0")"

# Requires JDK 17 and Android SDK platform 34 + build-tools 34.0.0.
# Set JAVA_HOME and ANDROID_HOME (or ANDROID_SDK_ROOT) if they are not on PATH.
JAVA_HOME="${JAVA_HOME:-$HOME/workspace/tools/jdk}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/workspace/tools/android-sdk}}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

rm -rf build
mkdir -p build/gen build/classes build/dex

# Resources + manifest (+ assets)
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/noads-unsigned.apk \
    -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml \
    -A assets \
    --java build/gen \
    build/res.zip

# Java sources
find src build/gen -name '*.java' > build/sources.txt
javac -source 8 -target 8 -nowarn -encoding UTF-8 \
    -cp "$ANDROID_JAR" \
    -d build/classes @build/sources.txt

# Dex
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output build/dex \
    $(find build/classes -name '*.class')

# Add dex to apk, align, sign
cp build/noads-unsigned.apk build/noads.apk
(cd build/dex && zip -q ../noads.apk classes.dex)
"$BT/zipalign" -f 4 build/noads.apk build/noads-aligned.apk

if [ ! -f noads.keystore ]; then
    keytool -genkeypair -keystore noads.keystore -alias noads \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass ${NOADS_KEYSTORE_PASS:?Set NOADS_KEYSTORE_PASS} -keypass ${NOADS_KEYSTORE_PASS:?Set NOADS_KEYSTORE_PASS} \
        -dname "CN=NoAds, O=Robby, C=US"
fi
"$BT/apksigner" sign --ks noads.keystore \
    --ks-pass pass:${NOADS_KEYSTORE_PASS:?Set NOADS_KEYSTORE_PASS} --key-pass pass:${NOADS_KEYSTORE_PASS:?Set NOADS_KEYSTORE_PASS} \
    --out build/NoAds.apk build/noads-aligned.apk

"$BT/apksigner" verify --verbose build/NoAds.apk
"$BT/aapt2" dump badging build/NoAds.apk | head -5
ls -lh build/NoAds.apk
