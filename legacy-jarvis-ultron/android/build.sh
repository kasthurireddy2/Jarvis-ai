#!/bin/bash
# Manual APK build for JARVIS (no Gradle daemon needed).
# The Gradle daemon handshake fails in this sandbox ("Could not receive a
# message from the daemon"), so this script builds the APK directly with
# aapt2 + javac + d8 + zipalign + apksigner.
# Requirements: JDK 17 and Android SDK at $ANDROID_SDK_ROOT (or
# ~/workspace/android-sdk), with platforms/android-34 and
# build-tools/34.0.0 installed.
set -e
SDK="${ANDROID_SDK_ROOT:-$HOME/workspace/android-sdk}"
JDK="$SDK/jdk17"
export JAVA_HOME="$JDK"
export PATH="$JDK/bin:$PATH"
BT="$SDK/build-tools/34.0.0"
cd "$(dirname "$0")"

# Preserve the debug keystore across rebuilds: build-manual is wiped below,
# and a fresh key would make Android refuse to install over the previous APK.
if [ -f build-manual/debug.keystore ]; then
  cp build-manual/debug.keystore debug.keystore
fi

rm -rf build-manual
mkdir -p build-manual/gen build-manual/obj build-manual/dex

# Restore the preserved keystore (or the project-root copy) into build-manual.
if [ -f debug.keystore ]; then
  cp debug.keystore build-manual/debug.keystore
fi

"$BT/aapt2" compile --dir app/src/main/res -o build-manual/compiled.zip
"$BT/aapt2" link -I "$SDK/platforms/android-34/android.jar" \
  --manifest app/src/main/AndroidManifest.xml --java build-manual/gen \
  --version-code 11 --version-name 2.7-tokenfix --min-sdk-version 24 --target-sdk-version 33 \
  -o build-manual/app.unaligned.apk build-manual/compiled.zip

"$JDK/bin/javac" -encoding UTF-8 -source 8 -target 8 \
  -cp "$SDK/platforms/android-34/android.jar" -d build-manual/obj \
  $(find build-manual/gen -name "*.java") \
  $(find app/src/main/java -name "*.java")

"$BT/d8" --release --min-api 24 --lib "$SDK/platforms/android-34/android.jar" \
  --output build-manual/dex $(find build-manual/obj -name "*.class")

cp build-manual/dex/classes.dex build-manual/
cd build-manual
# Add dex deterministically without host-specific zip extra fields.
python3 - <<'PYEOF'
import zipfile
with zipfile.ZipFile('app.unaligned.apk', 'a', compression=zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    info = zipfile.ZipInfo('classes.dex', date_time=(1980, 1, 1, 0, 0, 0))
    info.compress_type = zipfile.ZIP_DEFLATED
    info.external_attr = 0o644 << 16
    z.writestr(info, open('classes.dex', 'rb').read())
PYEOF
# Page-align stored entries (resources.arsc/icons) for modern Android.
"$BT/zipalign" -p -f 4096 app.unaligned.apk app-aligned.apk
"$BT/zipalign" -c -p 4096 app-aligned.apk
[ -f debug.keystore ] || "$JDK/bin/keytool" -genkeypair -keystore debug.keystore \
  -storepass android -alias androiddebugkey -keypass android \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Kasthuri Reddy, OU=JARVIS, O=Kasthuri, C=IN"
# Explicit v1+v2+v3: some OEM installers are stricter than apksigner defaults.
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android \
  --key-pass pass:android --min-sdk-version 24 --max-sdk-version 34 \
  --v1-signing-enabled true --v2-signing-enabled true \
  --v3-signing-enabled true --v4-signing-enabled false \
  --out app-debug.apk app-aligned.apk
"$BT/apksigner" verify --verbose --min-sdk-version 24 --max-sdk-version 34 app-debug.apk
"$BT/zipalign" -c -p 4096 app-debug.apk

mkdir -p ../app/build/outputs/apk/debug
cp app-debug.apk ../app/build/outputs/apk/debug/app-debug.apk
echo "APK built: app/build/outputs/apk/debug/app-debug.apk"
ls -lh ../app/build/outputs/apk/debug/app-debug.apk
