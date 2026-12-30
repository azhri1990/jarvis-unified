#!/usr/bin/env bash
# Gradle-free JARVIS Deck APK builder (Framework Java only, no AndroidX).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-/root/Android/Sdk}"
BT="$SDK/build-tools/36.0.0"
ANDROID_JAR="$SDK/platforms/android-36/android.jar"
BUILD="$ROOT/build"
DIST="$ROOT/dist"
KS_DIR="$ROOT/keystore"
KS="$KS_DIR/jarvis-deck.jks"
KS_PROPS="$KS_DIR/keystore.properties"
VERSION_NAME="3.8.6"
VERSION_CODE="22"
OUT="$DIST/JarvisDeck-$VERSION_NAME.apk"

for tool in aapt2 d8 zipalign apksigner; do
    [ -x "$BT/$tool" ] || { echo "Missing $BT/$tool" >&2; exit 1; }
done
[ -f "$ANDROID_JAR" ] || { echo "Missing $ANDROID_JAR" >&2; exit 1; }

rm -rf "$BUILD"
mkdir -p "$BUILD/compiled" "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$DIST" "$KS_DIR"

echo "[1/7] Compile resources"
"$BT/aapt2" compile --dir "$ROOT/res" -o "$BUILD/compiled/res.zip"
"$BT/aapt2" link \
    -o "$BUILD/base.apk" \
    -I "$ANDROID_JAR" \
    --manifest "$ROOT/AndroidManifest.xml" \
    -R "$BUILD/compiled/res.zip" \
    --java "$BUILD/gen" \
    --version-code "$VERSION_CODE" \
    --version-name "$VERSION_NAME" \
    --auto-add-overlay

echo "[2/7] Compile Java (source/target 8)"
mapfile -t SOURCES < <(find "$ROOT/src" "$BUILD/gen" -name '*.java' | sort)
javac -source 8 -target 8 -Xlint:-options -encoding UTF-8 \
    -classpath "$ANDROID_JAR" -d "$BUILD/classes" "${SOURCES[@]}"

echo "[3/7] Dex (D8 release, min-api 26)"
mapfile -t CLASSES < <(find "$BUILD/classes" -name '*.class' | sort)
"$BT/d8" --release --min-api 26 --lib "$ANDROID_JAR" \
    --output "$BUILD/dex" "${CLASSES[@]}"

echo "[4/7] Assemble APK"
python3 - "$BUILD/base.apk" "$BUILD/dex/classes.dex" "$BUILD/withdex.apk" <<'PY'
import shutil, sys, zipfile
shutil.copyfile(sys.argv[1], sys.argv[3])
with zipfile.ZipFile(sys.argv[3], 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(sys.argv[2], 'classes.dex')
PY
"$BT/zipalign" -f 4 "$BUILD/withdex.apk" "$BUILD/aligned.apk"

echo "[5/7] Ensure signing keystore"
if [ ! -f "$KS" ] || [ ! -f "$KS_PROPS" ]; then
    PASS="$(python3 -c 'import secrets; print(secrets.token_hex(16))')"
    printf 'storepass=%s\nkeypass=%s\nalias=jarvisdeck\n' "$PASS" "$PASS" > "$KS_PROPS"
    chmod 600 "$KS_PROPS"
    keytool -genkeypair -v \
        -keystore "$KS" -storetype PKCS12 -storepass "$PASS" -keypass "$PASS" \
        -alias jarvisdeck -keyalg RSA -keysize 4096 -validity 10950 \
        -dname "CN=Iron Jarvis Deck, OU=Deck, O=IronJarvis, L=Local, ST=Local, C=GB" >/dev/null
    chmod 600 "$KS"
fi
# shellcheck disable=SC1090
set -a; source "$KS_PROPS"; set +a

echo "[6/7] Sign & verify"
"$BT/apksigner" sign \
    --ks "$KS" --ks-type PKCS12 --ks-pass "pass:$storepass" --key-pass "pass:$keypass" \
    --ks-key-alias "$alias" --v1-signing-enabled true --v2-signing-enabled true \
    --out "$OUT" "$BUILD/aligned.apk"
"$BT/apksigner" verify --print-certs "$OUT"
"$BT/aapt2" dump badging "$OUT" | head -n 14

echo "[7/7] Publish to Downloads (best effort)"
DL="/storage/emulated/0/Download"
if [ -d "$DL" ] && [ -w "$DL" ]; then
    cp -f "$OUT" "$DL/$(basename "$OUT")" || echo "Copy to Downloads skipped" >&2
fi
echo "Built: $OUT"
