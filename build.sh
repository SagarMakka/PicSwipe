#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to the SDK directory}"
bt="$ANDROID_HOME/build-tools/${BUILD_TOOLS:-35.0.0}"
jar="$ANDROID_HOME/platforms/android-36/android.jar"
src="app/src/main"
mkdir -p out/{gen,classes,dex}
rm -rf out/{gen,classes,dex}/*
"$bt/aapt2" compile --dir "$src/res" -o out/res.zip
sed 's#<manifest #<manifest package="in.picswipe.studio" #' "$src/AndroidManifest.xml" > out/AndroidManifest.xml
"$bt/aapt2" link -I "$jar" --manifest out/AndroidManifest.xml --java out/gen --min-sdk-version 30 --target-sdk-version 36 --version-code 4 --version-name 3.0 -o out/base.apk out/res.zip
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$bt/core-lambda-stubs.jar:$jar" -Xlint:-options -d out/classes $(find out/gen "$src/java" -name '*.java')
"$bt/d8" --release --lib "$jar" --min-api 30 --output out/dex $(find out/classes -name '*.class')
(cd out/dex; zip -q -u ../base.apk classes.dex)
"$bt/zipalign" -f 4 out/base.apk out/aligned.apk
if [[ -z "${KEYSTORE:-}" ]]; then
  KEYSTORE="out/local.p12"
  PASSFILE="out/pass"
  if [[ ! -f "$KEYSTORE" ]]; then
    umask 077
    openssl rand -hex 24 > "$PASSFILE"
    keytool -genkeypair -alias picswipe -keystore "$KEYSTORE" -storepass:file "$PASSFILE" -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=PicSwipe Local"
  fi
fi
"$bt/apksigner" sign --ks "$KEYSTORE" --ks-pass "file:$PASSFILE" --v4-signing-enabled false --out out/PicSwipe.apk out/aligned.apk
"$bt/apksigner" verify --verbose out/PicSwipe.apk
