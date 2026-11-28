#!/bin/bash
# CoverFlazw 构建脚本：aapt2 + javac + d8 + zipalign + apksigner（无 Gradle）
set -e

SDK=/home/user/android-build/sdk
BT=$SDK/build-tools/34.0.0
AJAR=$SDK/platforms/android-34/android.jar
JAVA_HOME=/home/user/android-build/jdk17
export JAVA_HOME
JAVA=$JAVA_HOME/bin/java
JAVAC=$JAVA_HOME/bin/javac

PROJ=$(cd "$(dirname "$0")" && pwd)
OUT=$PROJ/build
rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "[1/6] aapt2 compile"
"$BT/aapt2" compile --dir "$PROJ/res" -o "$OUT/res.zip"

echo "[2/6] aapt2 link"
"$BT/aapt2" link \
  -I "$AJAR" \
  --manifest "$PROJ/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 28 \
  --target-sdk-version 36 \
  --version-code 406 --version-name 4.0.6 \
  -o "$OUT/base.apk" \
  "$OUT/res.zip"

echo "[3/6] javac"
find "$PROJ/src" -name '*.java' > "$OUT/sources.txt"
find "$OUT/gen" -name '*.java' >> "$OUT/sources.txt"
"$JAVAC" -source 1.8 -target 1.8 -encoding UTF-8 -nowarn \
  -bootclasspath "$AJAR" -classpath "$AJAR" \
  -d "$OUT/classes" @"$OUT/sources.txt" 2>&1 | grep -v "bootstrap class path" || true

echo "[4/6] d8"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
(cd "$OUT" && "$BT/d8" --release --min-api 28 --lib "$AJAR" \
  --output "$OUT/dex" $(cat "$OUT/classes.txt"))

echo "[5/6] package dex"
cp "$OUT/base.apk" "$OUT/app.unsigned.apk"
(cd "$OUT/dex" && zip -q -j "$OUT/app.unsigned.apk" classes.dex)

echo "[6/6] zipalign + sign"
"$BT/zipalign" -f 4 "$OUT/app.unsigned.apk" "$OUT/app.aligned.apk"
KEYSTORE=$HOME/.coverflazw.keystore
if [ ! -f "$KEYSTORE" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -v -keystore "$KEYSTORE" \
    -alias coverflazw -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass coverflazw -keypass coverflazw \
    -dname "CN=CoverFlazw, OU=Music, O=Cover, L=Jilin, ST=Jilin, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:coverflazw --key-pass pass:coverflazw \
  --ks-key-alias coverflazw --v1-signing-enabled true --v2-signing-enabled true \
  --out "$PROJ/CoverFlazw-4.0.6-liquidglass.apk" "$OUT/app.aligned.apk"

echo "=== verify ==="
"$BT/apksigner" verify --verbose "$PROJ/CoverFlazw-4.0.6-liquidglass.apk" | head -8
"$BT/zipalign" -c 4 "$PROJ/CoverFlazw-4.0.6-liquidglass.apk" && echo "zipalign OK"
ls -la "$PROJ/CoverFlazw-4.0.6-liquidglass.apk"
