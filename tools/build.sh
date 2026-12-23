#!/usr/bin/env bash
# 无 gradle 构建：aapt2 → javac → d8 → 合并 dex → 未签名 APK（签名由 apk_reverse_sign 完成）
set -u

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LIB="$ROOT/tools/libs"
AAPT2="$ROOT/tools/bin/aapt2"
BUILD="$ROOT/build/shell"
OUT="$ROOT/dist"
NAME="qqxw-shell"

rm -rf "$BUILD"
mkdir -p "$BUILD"/gen "$BUILD"/classes "$BUILD"/dex "$OUT"

echo "[1/4] aapt2 compile/link"
"$AAPT2" compile --dir "$ROOT/shell/res" -o "$BUILD/res.zip" || exit 1
"$AAPT2" link -o "$BUILD/base.apk" \
  -I "$LIB/android.jar" \
  --manifest "$ROOT/shell/AndroidManifest.xml" \
  -A "$ROOT/shell/assets" \
  --java "$BUILD/gen" \
  "$BUILD/res.zip" || exit 1

echo "[2/4] javac"
find "$ROOT/api/src" "$ROOT/shell/src" "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
javac --release 8 -encoding UTF-8 -cp "$LIB/android.jar:$LIB/api-82.jar" -d "$BUILD/classes" @"$BUILD/sources.txt" || exit 1
jar cf "$OUT/qqxw-api.jar" -C "$BUILD/classes" com/operit/qqxposed/api || exit 1
echo "api jar: $OUT/qqxw-api.jar"

echo "[3/4] d8"
find "$BUILD/classes" -name '*.class' > "$BUILD/classes.txt"
java -cp "$LIB/r8.jar" com.android.tools.r8.D8 --lib "$LIB/android.jar" --min-api 29 --output "$BUILD/dex" @"$BUILD/classes.txt" || exit 1

echo "[4/4] package"
python3 - "$BUILD/base.apk" "$BUILD/dex/classes.dex" "$OUT/$NAME-unsigned.apk" <<'PY' || exit 1
import sys, shutil, zipfile
base, dex, out = sys.argv[1], sys.argv[2], sys.argv[3]
shutil.copyfile(base, out)
with zipfile.ZipFile(out, "a") as z:
    z.write(dex, "classes.dex")
PY
cp "$OUT/$NAME-unsigned.apk" "$BUILD/$NAME-unsigned.apk"
echo "OK  $OUT/$NAME-unsigned.apk"