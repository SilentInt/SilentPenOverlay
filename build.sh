#!/usr/bin/env bash
# 不依赖 Gradle 的构建脚本：aapt2 + javac + d8 + zipalign + apksigner
#
# 环境变量（都有默认值，Windows 下按需覆盖）：
#   ANDROID_SDK_ROOT / ANDROID_HOME  SDK 根目录
#   BUILD_TOOLS                      build-tools 版本目录
#   ANDROID_JAR                      android.jar 路径
set -e

# Windows Git Bash 下避免路径被自动转换
export MSYS_NO_PATHCONV=1

DIR="$(dirname "$0")"
PROJ="$(cd "$DIR" && pwd -W 2>/dev/null)"
[ -z "$PROJ" ] && PROJ="$(cd "$DIR" && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-C:/tools/android-sdk}}"

BT="${BUILD_TOOLS:-$(ls -d "$SDK"/build-tools/*/ 2>/dev/null | sort -V | tail -1)}"
BT="${BT%/}"
AJ="${ANDROID_JAR:-$(ls "$SDK"/platforms/*/android.jar 2>/dev/null | sort -V | tail -1)}"

if [ -z "$BT" ] || [ ! -d "$BT" ]; then
  echo "!! 找不到 build-tools，请设置 BUILD_TOOLS 或 ANDROID_SDK_ROOT"; exit 1
fi
if [ -z "$AJ" ] || [ ! -f "$AJ" ]; then
  echo "!! 找不到 android.jar，请设置 ANDROID_JAR 或 ANDROID_SDK_ROOT"; exit 1
fi

echo "SDK : $SDK"
echo "BT  : $BT"
echo "JAR : $AJ"

OUT="$PROJ/build"
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex"

echo "==> javac"
find "$PROJ/src" -name "*.java" > "$OUT/sources.txt"
javac -source 8 -target 8 -encoding UTF-8 -nowarn \
      -bootclasspath "$AJ" -classpath "$AJ" \
      -d "$OUT/classes" @"$OUT/sources.txt"

echo "==> d8"
find "$OUT/classes" -name "*.class" > "$OUT/classes.txt"
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
     --min-api 25 --lib "$AJ" --output "$OUT/dex" @"$OUT/classes.txt"

echo "==> aapt2 link"
AAPT2="$BT/aapt2"
[ -x "$AAPT2.exe" ] && AAPT2="$BT/aapt2.exe"
"$AAPT2" link -o "$OUT/base.apk" -I "$AJ" \
     --manifest "$PROJ/AndroidManifest.xml" \
     --min-sdk-version 25 --target-sdk-version 27

echo "==> 打包 dex"
python - "$OUT/base.apk" "$OUT/dex/classes.dex" "$OUT/unsigned.apk" <<'PY'
import sys, zipfile, shutil
src, dex, dst = sys.argv[1:4]
shutil.copyfile(src, dst)
with zipfile.ZipFile(dst, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(dex, 'classes.dex')
PY

echo "==> 对齐"
ZIPALIGN="$BT/zipalign"
[ -x "$ZIPALIGN.exe" ] && ZIPALIGN="$BT/zipalign.exe"
"$ZIPALIGN" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

KS="$PROJ/keystore.jks"
if [ ! -f "$KS" ]; then
  echo "==> 生成签名密钥（仅本地，已 gitignore）"
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
          -alias pen -keyalg RSA -keysize 2048 -validity 10000 \
          -dname "CN=SilentPen-Alita, O=SilentInt, C=CN" >/dev/null 2>&1
fi

echo "==> 签名"
java -jar "$BT/lib/apksigner.jar" sign --ks "$KS" --ks-pass pass:android \
     --key-pass pass:android --out "$PROJ/SilentPen-Alita.apk" "$OUT/aligned.apk"

java -jar "$BT/lib/apksigner.jar" verify "$PROJ/SilentPen-Alita.apk"
echo "==> 完成: $PROJ/SilentPen-Alita.apk"
