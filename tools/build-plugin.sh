#!/usr/bin/env bash
# 插件构建：aapt2 link（无资源）→ javac → d8 → 合并 dex → 未签名 APK
# 用法：bash tools/build-plugin.sh plugins/hello
set -u

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PLUGIN="$1"
ID="$(basename "$PLUGIN")"
LIB="$ROOT/tools/libs"
AAPT2="$ROOT/tools/bin/aapt2"
BUILD="$ROOT/build/plugin-$ID"
OUT="$ROOT/dist"
NAME="$ID-plugin"

if [ ! -f "$OUT/qqxw-api.jar" ]; then
  echo "缺少 $OUT/qqxw-api.jar，先跑 tools/build.sh"
  exit 1
fi

rm -rf "$BUILD"
mkdir -p "$BUILD"/classes "$BUILD"/dex "$OUT"

echo "[1/3] aapt2 link manifest"
ASSETS_OPT=""
if [ -d "$PLUGIN/assets" ]; then ASSETS_OPT="-A $PLUGIN/assets"; fi
"$AAPT2" link -o "$BUILD/base.apk" -I "$LIB/android.jar" --manifest "$PLUGIN/AndroidManifest.xml" $ASSETS_OPT || exit 1

echo "[2/3] javac + d8"
find "$PLUGIN/src" -name '*.java' > "$BUILD/sources.txt"
javac --release 8 -encoding UTF-8 -cp "$LIB/android.jar:$LIB/api-82.jar:$OUT/qqxw-api.jar" \
  -d "$BUILD/classes" @"$BUILD/sources.txt" || exit 1
find "$BUILD/classes" -name '*.class' > "$BUILD/classes.txt"
java -cp "$LIB/r8.jar" com.android.tools.r8.D8 --lib "$LIB/android.jar" --min-api 29 \
  --output "$BUILD/dex" @"$BUILD/classes.txt" || exit 1

echo "[3/3] package"
python3 - "$BUILD/base.apk" "$BUILD/dex/classes.dex" "$OUT/$NAME-unsigned.apk" <<'PY' || exit 1
import sys, shutil, zipfile
base, dex, out = sys.argv[1], sys.argv[2], sys.argv[3]
shutil.copyfile(base, out)
with zipfile.ZipFile(out, "a") as z:
    z.write(dex, "classes.dex")
PY
echo "OK  $OUT/$NAME-unsigned.apk"