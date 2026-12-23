#!/usr/bin/env bash
# Manual APK build without Gradle (Gradle daemon may not run everywhere).
# Needs: JDK 17 (JAVA_HOME or java in PATH) and Android SDK with
# platforms/android-34 and build-tools/34.0.0 (ANDROID_HOME).
set -euo pipefail
cd "$(dirname "$0")"

: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}"
if [ -n "${JAVA_HOME:-}" ]; then PATH="$JAVA_HOME/bin:$PATH"; fi
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
JAVAC_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
KEYTOOL_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}keytool"
BT="$ANDROID_HOME/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
WORK="build/manual"
rm -rf "$WORK"
mkdir -p "$WORK/classes" "$WORK/dex"

# aapt2 needs a package attribute; AGP takes it from namespace instead,
# so inject it into a temporary copy of the manifest.
sed 's|<manifest |<manifest package="com.hak78.fmradiodz" |' \
  app/src/main/AndroidManifest.xml > "$WORK/AndroidManifest.xml"

# Legacy launcher PNGs are generated (stdlib python3), not kept in git.
if [ ! -f app/src/main/res/mipmap-xxxhdpi/ic_launcher.png ]; then
  python3 tools/make_icon.py
fi

"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/res.zip"

"$BT/aapt2" link \
  --manifest "$WORK/AndroidManifest.xml" \
  -I "$ANDROID_JAR" \
  "$WORK/res.zip" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --version-code 5 \
  --version-name 0.5 \
  --rename-manifest-package com.hak78.fmradiodz \
  -o "$WORK/unsigned.apk"

# Shizuku API jars (extracted from libs/*.aar, dev.rikka.shizuku 13.1.5).
# The .aar binaries are not kept in git; fetch them from Maven Central
# when missing so a fresh copy builds.
mkdir -p libs build/libs
for a in api provider aidl shared; do
  if [ ! -f "libs/shizuku-$a.aar" ]; then
    curl -fsSL -o "libs/shizuku-$a.aar" \
      "https://repo1.maven.org/maven2/dev/rikka/shizuku/$a/13.1.5/$a-13.1.5.aar"
  fi
done
for a in api provider aidl shared; do
  if [ ! -f "build/libs/shizuku-$a.jar" ]; then
    unzip -o -q "libs/shizuku-$a.aar" classes.jar -d "build/libs/$a"
    mv "build/libs/$a/classes.jar" "build/libs/shizuku-$a.jar"
  fi
done
SHIZUKU_JARS="build/libs/shizuku-api.jar:build/libs/shizuku-provider.jar:build/libs/shizuku-aidl.jar:build/libs/shizuku-shared.jar"

"$JAVAC_BIN" -encoding UTF-8 -source 17 -target 17 \
  -classpath "$ANDROID_JAR:$SHIZUKU_JARS" \
  -d "$WORK/classes" \
  app/src/main/java/com/hak78/fmradiodz/*.java

"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 \
  --output "$WORK/dex" \
  $(find "$WORK/classes" -name '*.class') \
  build/libs/shizuku-api.jar build/libs/shizuku-provider.jar \
  build/libs/shizuku-aidl.jar build/libs/shizuku-shared.jar

cp "$WORK/unsigned.apk" "$WORK/with-dex.apk"
(cd "$WORK/dex" && zip -q "../with-dex.apk" classes.dex)

"$BT/zipalign" -f 4 "$WORK/with-dex.apk" "$WORK/aligned.apk"

if [ ! -f debug.keystore ]; then
  "$KEYTOOL_BIN" -genkeypair -keystore debug.keystore \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

"$BT/apksigner" sign --ks debug.keystore \
  --ks-pass pass:android --key-pass pass:android \
  --out sayyad-dhabdhabat.apk "$WORK/aligned.apk"

"$BT/apksigner" verify sayyad-dhabdhabat.apk
ls -lh sayyad-dhabdhabat.apk
