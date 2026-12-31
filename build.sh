#!/bin/bash
# Usage: ./build.sh [out.apk] (default: build/iJoyDash-v46_18.apk)
set -euo pipefail
SRC="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
: "${SDK:?Set ANDROID_SDK_ROOT or ANDROID_HOME}"
: "${ECJ_JAR:?Set ECJ_JAR to the path to ecj.jar}"
: "${PLATFORM_KEY:?Set PLATFORM_KEY to your head unit signing key (.pk8)}"
: "${PLATFORM_CERT:?Set PLATFORM_CERT to the matching certificate (.pem)}"
if [ -n "${JAVA_HOME:-}" ]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
AJ="$SDK/platforms/android-28/android.jar"
BT="$SDK/build-tools/34.0.0"
STUB="${CAR_STUB_DEX:-$SRC/classes2.dex}"
for file in "$AJ" "$ECJ_JAR" "$PLATFORM_KEY" "$PLATFORM_CERT" "$STUB"; do
  [ -r "$file" ] || { printf 'Missing required build input: %s\n' "$file" >&2; exit 1; }
done
OUT="${1:-$SRC/build/iJoyDash-v46_18.apk}"
mkdir -p "$SRC/build" "$(dirname "$OUT")"
B=$(mktemp -d "$SRC/build/tmp.XXXXXX")
trap 'rm -rf "$B"' EXIT
mkdir -p "$B/pkg" "$B/gen" "$B/classes" "$B/dex"
"$BT/aapt2" compile --dir "$SRC/src/main/res" -o "$B/res.zip"
"$BT/aapt2" link -o "$B/pkg/base.apk" -I "$AJ" \
  --manifest "$SRC/src/main/AndroidManifest.xml" --java "$B/gen" \
  --min-sdk-version 28 --target-sdk-version 28 "$B/res.zip"
find "$SRC/src/main/java" "$B/gen" -name '*.java' > "$B/srcs.txt"
java -jar "$ECJ_JAR" -1.8 -nowarn -bootclasspath "$AJ:$BT/core-lambda-stubs.jar" \
  -classpath "$AJ" -d "$B/classes" @"$B/srcs.txt"
(cd "$B/classes" && zip -q -r ../classes.jar .)
"$BT/d8" --lib "$AJ" --min-api 28 --output "$B/dex" "$B/classes.jar"
cp "$B/pkg/base.apk" "$B/pkg/app.apk"
(cd "$B/dex" && zip -q ../pkg/app.apk classes.dex)
cp "$STUB" "$B/dex/classes2.dex"
zip -q -j "$B/pkg/app.apk" "$B/dex/classes2.dex"
"$BT/zipalign" -f 4 "$B/pkg/app.apk" "$B/pkg/aligned.apk"
"$BT/apksigner" sign --key "$PLATFORM_KEY" --cert "$PLATFORM_CERT" --out "$OUT" "$B/pkg/aligned.apk"
"$BT/zipalign" -c 4 "$OUT"
"$BT/apksigner" verify "$OUT"
cp "$OUT" "${OUT%.apk}.ijapk"
printf 'OK: %s\n' "$OUT"
