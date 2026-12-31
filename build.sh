#!/usr/bin/env bash
# 他律 · 不依赖 Gradle 的构建脚本：aapt2 → javac → d8 → zipalign → apksigner
# 需要 JDK 17+；Android SDK（platform 34 + build-tools 34.0.0）会优先用 ANDROID_HOME，
# 找不到就自动下载最小 SDK 到 .toolchain/sdk。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
API=34
BT=34.0.0
VERSION="$(grep -oE 'android:versionName="[^"]+"' "$ROOT/app/src/main/AndroidManifest.xml" | head -1 | cut -d'"' -f2)"

if ! command -v java >/dev/null 2>&1; then
  echo "错误：没有找到 java。请先安装 JDK 17 并设置 JAVA_HOME。" >&2
  exit 1
fi

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ] || [ ! -f "$SDK/platforms/android-$API/android.jar" ] || [ ! -x "$SDK/build-tools/$BT/aapt2" ]; then
  SDK="$ROOT/.toolchain/sdk"
  if [ ! -f "$SDK/platforms/android-$API/android.jar" ] || [ ! -x "$SDK/build-tools/$BT/aapt2" ]; then
    echo "==> 下载 Android 命令行工具到 $SDK"
    mkdir -p "$SDK/cmdline-tools" "$ROOT/.toolchain/tmp"
    curl -fsSL --retry 3 -o "$ROOT/.toolchain/tmp/cmdline-tools.zip" \
      "https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip"
    rm -rf "$SDK/cmdline-tools/latest" "$ROOT/.toolchain/tmp/cmdline-tools"
    unzip -q -o "$ROOT/.toolchain/tmp/cmdline-tools.zip" -d "$ROOT/.toolchain/tmp"
    mv "$ROOT/.toolchain/tmp/cmdline-tools" "$SDK/cmdline-tools/latest"
    yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" --licenses >/dev/null 2>&1 || true
    "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" "platforms;android-$API" "build-tools;$BT" >/dev/null
  fi
fi

AAPT2="$SDK/build-tools/$BT/aapt2"
D8="$SDK/build-tools/$BT/d8"
ZIPALIGN="$SDK/build-tools/$BT/zipalign"
APKSIGNER="$SDK/build-tools/$BT/apksigner"
ANDROID_JAR="$SDK/platforms/android-$API/android.jar"

BUILD="$ROOT/build"
rm -rf "$BUILD"
mkdir -p "$BUILD/res" "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$ROOT/dist"

echo "==> 编译资源 (aapt2)"
"$AAPT2" compile --dir "$ROOT/app/src/main/res" -o "$BUILD/res/res.zip"
"$AAPT2" link \
  -o "$BUILD/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  -R "$BUILD/res/res.zip" \
  --java "$BUILD/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --auto-add-overlay

echo "==> 编译 Java 源码"
find "$ROOT/app/src/main/java" "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
LIBS_CP="$ANDROID_JAR"
for j in "$ROOT"/app/libs/*.jar; do
  [ -f "$j" ] && LIBS_CP="$LIBS_CP:$j"
done
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
  -classpath "$LIBS_CP" -d "$BUILD/classes" "@$BUILD/sources.txt"

echo "==> 生成 dex (d8)"
find "$BUILD/classes" -name '*.class' > "$BUILD/classes.txt"
"$D8" --release --lib "$ANDROID_JAR" --min-api 26 --output "$BUILD/dex" "@$BUILD/classes.txt" "$ROOT"/app/libs/*.jar

echo "==> 打包并签名"
cp "$BUILD/base.apk" "$BUILD/unsigned.apk"
(cd "$BUILD/dex" && zip -q -u "$BUILD/unsigned.apk" classes.dex)
"$ZIPALIGN" -f -p 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

KEYSTORE="$ROOT/signing/tailv.jks"
if [ ! -f "$KEYSTORE" ]; then
  echo "==> 生成自签名密钥 $KEYSTORE"
  mkdir -p "$ROOT/signing"
  keytool -genkeypair -keystore "$KEYSTORE" -alias tailv -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass tailvlock -keypass tailvlock \
    -dname "CN=Tailv, O=Personal, C=CN" >/dev/null 2>&1
fi

OUT="$ROOT/dist/tailv-$VERSION.apk"
"$APKSIGNER" sign \
  --ks "$KEYSTORE" --ks-key-alias tailv \
  --ks-pass pass:tailvlock --key-pass pass:tailvlock \
  --out "$OUT" "$BUILD/aligned.apk"
"$APKSIGNER" verify "$OUT"

echo ""
echo "构建完成：$OUT"
ls -lh "$OUT"
