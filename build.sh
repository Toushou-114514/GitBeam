#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:-/opt/android-sdk}"
BT="$SDK/build-tools/34.0.0"
PLATFORM="$SDK/platforms/android-34/android.jar"
VENDOR="${GITBEAM_VENDOR:-$ROOT/.deps}"
OUT="$ROOT/build"

if [ ! -f "$VENDOR/vendor_packages.txt" ]; then
  echo "Material dependencies missing in $VENDOR"
  echo "Run: python3 $ROOT/tools/fetch_deps.py --out $VENDOR"
  exit 1
fi

WRAP=()
if ! "$BT/aapt2" version >/dev/null 2>&1; then
  if command -v qemu-x86_64-static >/dev/null 2>&1; then
    WRAP=(qemu-x86_64-static)
  else
    echo "aapt2 cannot run here and qemu-x86_64-static is missing"
    exit 1
  fi
fi
AAPT2=("${WRAP[@]}" "$BT/aapt2")
ZIPALIGN=("${WRAP[@]}" "$BT/zipalign")

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "[1/7] aapt2 compile"
"${AAPT2[@]}" compile --dir "$ROOT/res" -o "$OUT/res.zip"

echo "[2/7] aapt2 link"
# Third-party AAR resources are linked as overlays, so their R classes are
# generated too and the resource ids match the merged table.
RES_ARGS=()
while IFS= read -r zip; do RES_ARGS+=(-R "$zip"); done < <(find "$VENDOR/libres" -name '*.zip' | sort)
PKGS="$(cat "$VENDOR/vendor_packages.txt")"
"${AAPT2[@]}" link \
  -o "$OUT/base.apk" \
  -I "$PLATFORM" \
  --manifest "$ROOT/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 33 \
  --version-code 4 \
  --version-name 1.1.0 \
  --auto-add-overlay \
  --extra-packages "$PKGS" \
  "${RES_ARGS[@]}" \
  "$OUT/res.zip"

echo "[3/7] javac"
find "$ROOT/src" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
JARS="$(paste -sd: "$VENDOR/vendor_jars.txt")"
javac -nowarn -encoding UTF-8 -source 8 -target 8 \
  -classpath "$PLATFORM:$JARS" \
  -d "$OUT/classes" @"$OUT/sources.txt"

echo "[4/7] d8"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
cp "$VENDOR/vendor_jars.txt" "$OUT/jars.txt"
"$BT/d8" --min-api 26 --lib "$PLATFORM" --output "$OUT/dex" --release \
  @"$OUT/classes.txt" @"$OUT/jars.txt"

echo "[5/7] package"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
python3 - "$OUT/unsigned.apk" "$OUT/dex" <<'PY'
import os
import sys
import zipfile

apk, dexdir = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    for name in sorted(os.listdir(dexdir)):
        if name.endswith(".dex"):
            z.write(os.path.join(dexdir, name), name)
PY

echo "[6/7] align"
"${ZIPALIGN[@]}" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[7/7] sign"
if [ ! -f "$ROOT/keystore.jks" ]; then
  keytool -genkeypair -keystore "$ROOT/keystore.jks" \
    -storepass gitbeam -keypass gitbeam -alias gitbeam \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=GitBeam, O=GitBeam, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$ROOT/keystore.jks" \
  --ks-pass pass:gitbeam --key-pass pass:gitbeam \
  --out "$OUT/GitBeam.apk" "$OUT/aligned.apk"

ls -lh "$OUT/GitBeam.apk"
echo "OK"
