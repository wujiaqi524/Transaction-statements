#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/.local/share/flow-build}
if [[ -z "${JAVA_HOME:-}" && -d "$SDK/amazon-corretto-17.0.21.1.2-linux-x64" ]]; then export JAVA_HOME="$SDK/amazon-corretto-17.0.21.1.2-linux-x64"; fi
export PATH="${JAVA_HOME:-/usr}/bin:$PATH"
BT=$SDK/build-tools/35.0.0
JAR=$SDK/platforms/android-35/android.jar
[[ -e "$JAR" ]] || { BT=$SDK/android-15; JAR=$SDK/android-35/android.jar; }
mkdir -p build dist
ZIP=build/zip4j.jar
if [[ ! -e "$ZIP" ]]; then
  if [[ -e "$SDK/zip4j.jar" ]]; then cp "$SDK/zip4j.jar" "$ZIP"; else
    curl -fLsS https://repo.maven.apache.org/maven2/net/lingala/zip4j/zip4j/2.11.5/zip4j-2.11.5.jar -o "$ZIP"
  fi
fi
echo "fee9a941f286166d4a19719d818f20e9f3addb3cbd7291c08b67f0e0ce75a9fd  $ZIP" | sha256sum -c -
SRC=src/cn/flow/book
TEMP=$(mktemp -d "$PWD/build/run-XXXXXXXX")
mkdir "$TEMP/classes"
javac -encoding UTF-8 --release 11 -cp "$ZIP" -d "$TEMP" "$SRC"/{Ledger,Bills,Vault}.java tests/*.java
java -ea -cp "$TEMP:$ZIP" cn.flow.book.Tests
[[ ${1:-} != test ]] || exit 0
"$BT/aapt2" compile --dir res -o "$TEMP/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml "$TEMP/res.zip" -o "$TEMP/base.apk"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" -cp "$ZIP" -d "$TEMP/classes" "$SRC"/*.java
"$BT/d8" --release --min-api 29 --lib "$JAR" --output "$TEMP" "$TEMP"/classes/cn/flow/book/*.class "$ZIP"
cp NOTICE-zip4j.txt "$TEMP/"
(cd "$TEMP"; jar uf base.apk classes.dex NOTICE-zip4j.txt)
"$BT/zipalign" -f 4 "$TEMP/base.apk" "$TEMP/aligned.apk"
umask 077
KEYDIR=${FLOW_KEYS:-$HOME/.local/share/flow-signing}
mkdir -p "$KEYDIR"
if [[ ! -e "$KEYDIR/release.p12" && ! -e "$KEYDIR/key.pass" ]]; then
  openssl rand -hex 32 > "$KEYDIR/key.pass"
  keytool -genkeypair -keystore "$KEYDIR/release.p12" -storepass:file "$KEYDIR/key.pass" -alias release -keyalg RSA -keysize 3072 -validity 15000 -dname "CN=Flow Personal"
fi
APK=dist/Flow-0.1.0.apk
"$BT/apksigner" sign --ks "$KEYDIR/release.p12" --ks-pass "file:$KEYDIR/key.pass" --out "$APK" "$TEMP/aligned.apk"
"$BT/apksigner" verify --verbose --print-certs "$APK"
(cd dist; sha256sum Flow-0.1.0.apk > SHA256.txt)
chmod 644 "$APK" dist/SHA256.txt
