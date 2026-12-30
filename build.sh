#!/usr/bin/env bash
# Builds AA Notification Shade without Gradle: aapt2, javac, d8, zipalign, apksigner
# (Android build-tools 37), against the Android 17 platform and the Android for Cars App Library.
#
# Needs:
#   /opt/asdk/bt/              build-tools (aapt2, d8, zipalign, apksigner)
#   /opt/asdk/android-37.jar   Android 17 platform jar
#   SIGN_KS, SIGN_PASS, SIGN_ALIAS environment variables (the release keystore is not in this zip)
# Libraries are downloaded into libs/ from Google's Maven and Maven Central on first build.
set -euo pipefail
cd "$(dirname "$0")"

BT=/opt/asdk/bt
API_JAR=/opt/asdk/android-37.jar
OUT=build
CAR_APP=androidx.car.app:app:1.7.0

if [ ! -d libs ] || [ -z "$(ls libs 2>/dev/null)" ]; then
  echo "== downloading libraries"
  python3 tools/resolve.py libs "$CAR_APP"
fi

rm -rf "$OUT"; mkdir -p "$OUT"/{gen,classes,flat,aar,dex}

echo "== unpacking libraries"
CP="$API_JAR"
LIB_JARS=()
EXTRA_PKGS=()
OVERLAYS=()
for f in libs/*; do
  n=$(basename "$f"); n=${n%.*}
  case "$f" in
    *.jar) LIB_JARS+=("$f") ;;
    *.aar)
      d="$OUT/aar/$n"; mkdir -p "$d"; (cd "$d" && unzip -q -o "../../../$f")
      [ -f "$d/classes.jar" ] && LIB_JARS+=("$d/classes.jar")
      for j in "$d"/libs/*.jar; do [ -f "$j" ] && LIB_JARS+=("$j"); done
      pkg=$(grep -o 'package="[^"]*' "$d/AndroidManifest.xml" | cut -d'"' -f2)
      if [ -d "$d/res" ] && [ -n "$(ls "$d/res")" ]; then
        "$BT/aapt2" compile --dir "$d/res" -o "$OUT/flat/$n.zip"
        OVERLAYS+=(-R "$OUT/flat/$n.zip")
        EXTRA_PKGS+=("$pkg")
      fi ;;
  esac
done
for j in "${LIB_JARS[@]}"; do CP="$CP:$j"; done

echo "== resources"
"$BT/aapt2" compile --dir res -o "$OUT/flat/app.zip"
EXTRA=$(IFS=:; echo "${EXTRA_PKGS[*]}")
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$API_JAR" --manifest AndroidManifest.xml \
    --java "$OUT/gen" --extra-packages "$EXTRA" --auto-add-overlay \
    --min-sdk-version 34 --target-sdk-version 37 \
    "$OUT/flat/app.zip" "${OVERLAYS[@]}"

echo "== javac"
javac -nowarn -Xlint:-options --release 11 -encoding UTF-8 \
      -cp "$CP" -d "$OUT/classes" \
      $(find src "$OUT/gen" -name '*.java') 2>&1 | grep -v -e '^Picked up' -e '^warning: \[options\]' || true
[ -n "$(find "$OUT/classes" -name 'CarShadeService.class')" ] || { echo "compile failed"; exit 1; }

echo "== dex"
( cd "$OUT/classes" && zip -q -r ../app-classes.jar . )
"$BT/d8" --release --min-api 34 --lib "$API_JAR" --output "$OUT/dex" \
    "$OUT/app-classes.jar" "${LIB_JARS[@]}" 2>&1 | grep -v -e '^Picked up' -e 'Warning in' -e 'Type `' -e '^$' || true

echo "== package"
( cd "$OUT/dex" && zip -q -j ../unsigned.apk classes*.dex )
# Java resources: the non-code files inside the library jars, which libraries read at runtime
# (as Gradle packages them). The Car App Library's car-app-api.level is one: without it the
# app can't answer Android Auto's first question and Android Auto reports "isn't responding".
mkdir -p "$OUT/javares"
for j in "${LIB_JARS[@]}"; do
  ( cd "$OUT/javares" && unzip -q -o "$OLDPWD/$j" -x '*.class' 'META-INF/MANIFEST.MF' 'META-INF/*.SF' \
        'META-INF/*.RSA' 'META-INF/*.DSA' 'META-INF/*.EC' 'META-INF/versions/*' 'module-info.class' \
        '*.kotlin_metadata' 'META-INF/LICENSE*' 'META-INF/NOTICE*' 'META-INF/*.txt' 2>/dev/null || true )
done
find "$OUT/javares" -type d -empty -delete
[ -n "$(ls -A "$OUT/javares" 2>/dev/null)" ] && ( cd "$OUT/javares" && zip -q -r ../unsigned.apk . )
# Fail the build if a resource the car library needs is missing.
APK_LIST=$(unzip -l "$OUT/unsigned.apk")
grep -q ' car-app-api.level$' <<< "$APK_LIST" || { echo "car-app-api.level missing from APK"; exit 1; }
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "== sign"
: "${SIGN_KS:?set SIGN_KS to the release keystore}" "${SIGN_PASS:?}" "${SIGN_ALIAS:?}"
VERSION=$(grep -o 'versionName="[^"]*' AndroidManifest.xml | cut -d'"' -f2)
APK="$OUT/AANotificationShade-$VERSION.apk"
"$BT/apksigner" sign --ks "$SIGN_KS" --ks-pass "pass:$SIGN_PASS" --key-pass "pass:$SIGN_PASS" \
    --ks-key-alias "$SIGN_ALIAS" --min-sdk-version 34 --out "$APK" "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose "$APK" 2>&1 | grep -v '^Picked up' | head -6
ls -la "$APK"
