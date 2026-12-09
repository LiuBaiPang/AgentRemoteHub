#!/bin/bash
# ZCode 远程壳 APK —— 命令行构建脚本（aapt2 + javac + d8 + apksigner）
# 用法: bash build.sh [版本号]   如: bash build.sh 1.2
set -e
cd "$(dirname "$0")"

VER="${1:-1.1}"
# versionCode 由版本号推导：1.1 -> 11, 1.2 -> 12（最多两位小节）
VC=$(echo "$VER" | awk -F. '{ printf "%d%02d", $1, $2 }')

SH="$VCI_SHARED"
AJAR="$SH/androidsdk/platforms/android-34/android.jar"
BT="$SH/androidsdk/build-tools/android-14"
R8="$SH/androidsdk/cmdline-tools/latest/lib/r8.jar"
OUT="build"
# 密钥放 build 外，保证每次构建签名一致（build 目录会被清空）
KEYSTORE="debug.jks"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes"

echo "[1/5] aapt2 compile res  (versionName=$VER versionCode=$VC)"
aapt2 compile --dir res -o "$OUT/res.zip"

echo "[2/5] aapt2 link (manifest + resources -> base.apk, gen R.java)"
aapt2 link -o "$OUT/base.apk" -I "$AJAR" \
    --manifest AndroidManifest.xml \
    --min-sdk-version 28 --target-sdk-version 28 \
    --version-code "$VC" --version-name "$VER" \
    --java "$OUT/gen" "$OUT/res.zip"

echo "[3/5] javac"
find src "$OUT/gen" -name "*.java" > "$OUT/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 \
    -bootclasspath "$AJAR" \
    -d "$OUT/classes" @"$OUT/sources.txt"

echo "[4/5] d8 -> classes.dex"
(cd "$OUT/classes" && jar cf ../classes.jar .)
java -cp "$R8" com.android.tools.r8.D8 \
    --lib "$AJAR" --min-api 28 \
    --output "$OUT" "$OUT/classes.jar"

echo "[5/5] add dex + sign"
(cd "$OUT" && jar uf base.apk classes.dex)

if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -keystore "$KEYSTORE" \
        -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=ZCode Shell, O=ZCode" > /dev/null 2>&1
    echo "    (首次生成签名密钥: $KEYSTORE，以后所有版本共用它)"
fi

bash "$BT/apksigner" sign \
    --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out "$OUT/zcode-shell.apk" "$OUT/base.apk"

bash "$BT/apksigner" verify --verbose "$OUT/zcode-shell.apk" | head -3
echo "----"
ls -la "$OUT/zcode-shell.apk"
echo "OK: $PWD/$OUT/zcode-shell.apk  (v$VER, versionCode $VC)"

# 产物同步到统一输出目录
OUTDIR="/storage/emulated/0/VCodingProjects/ZCODE安卓本地/apk输出"
mkdir -p "$OUTDIR"
cp "$OUT/zcode-shell.apk" "$OUTDIR/远程Agent链接中心-v${VER}.apk"
echo "已输出: $OUTDIR/远程Agent链接中心-v${VER}.apk"
