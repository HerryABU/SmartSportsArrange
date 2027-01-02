#!/usr/bin/env bash
# 构建手机端 APK：WebView 外壳 + 内嵌 Termux OpenJDK 21 + Spring Boot jar。
# 用法：build_apk.sh [arch] [jar] [runtime.zip] [out.apk]
#   arch 默认 aarch64（真机）；x86_64 用于 Waydroid/模拟器测试。
# 依赖（Linux）：Android SDK build-tools 34 + platform android-34、JDK 21、zip、keytool。
set -euo pipefail

ARCH="${1:-aarch64}"
ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-$HOME/apkbuild/sdk}"
BT="$SDK/build-tools/34.0.0"
PLATFORM_JAR=""
for v in 34 35 33; do
  if [ -f "$SDK/platforms/android-$v/android.jar" ]; then
    PLATFORM_JAR="$SDK/platforms/android-$v/android.jar"
    break
  fi
done
if [ -z "$PLATFORM_JAR" ]; then
  echo "android.jar not found under $SDK/platforms" >&2
  exit 1
fi

JAR="${2:-$ROOT/../sports-backend/target/sports-3.2.4.jar}"
RUNTIME_ZIP="${3:-$ROOT/build/runtime-$ARCH.zip}"
OUT="${4:-$ROOT/build/sports-mobile-$ARCH.apk}"
VERSION_NAME="${VERSION_NAME:-1.0.0}"
VERSION_CODE="${VERSION_CODE:-1}"

WORK="$ROOT/build/work-$ARCH"
rm -rf "$WORK"
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex" "$WORK/assets"

echo "[1/7] aapt2 compile/link"
"$BT/aapt2" compile --dir "$ROOT/app/res" -o "$WORK/res.zip"
"$BT/aapt2" link -o "$WORK/unsigned.apk" \
  -I "$PLATFORM_JAR" \
  --manifest "$ROOT/app/AndroidManifest.xml" \
  -R "$WORK/res.zip" \
  --java "$WORK/gen" \
  --auto-add-overlay \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME"

echo "[2/7] javac (--release 8)"
SRCS=$(find "$ROOT/app/src" "$WORK/gen" -name '*.java')
# -parameters：避免 JDK21 为内部类合成构造器写无名字的 MethodParameters，导致 d8 8.2.2 空指针
javac --release 8 -parameters -encoding UTF-8 -classpath "$PLATFORM_JAR" -d "$WORK/classes" $SRCS

echo "[3/7] d8 -> classes.dex"
CLASSES=$(find "$WORK/classes" -name '*.class')
"$BT/d8" --release --min-api 24 --lib "$PLATFORM_JAR" --output "$WORK/dex" $CLASSES

echo "[4/7] 打包 assets（jar + runtime.zip + tag）"
cp "$JAR" "$WORK/assets/app.jar"
cp "$RUNTIME_ZIP" "$WORK/assets/runtime.zip"
TAG="v1-${ARCH}-$(sha256sum "$JAR" | cut -c1-8)-$(sha256sum "$RUNTIME_ZIP" | cut -c1-8)"
printf '%s' "$TAG" > "$WORK/assets/runtime.tag"
cp "$WORK/unsigned.apk" "$WORK/app-unsigned.apk"
# 注意必须带 assets/ 前缀：Android AssetManager 只从 APK 的 assets/ 目录读取
(cd "$WORK" && zip -q -0 "$WORK/app-unsigned.apk" assets/app.jar assets/runtime.zip assets/runtime.tag)
(cd "$WORK/dex" && zip -q "$WORK/app-unsigned.apk" classes.dex)

echo "[5/7] zipalign"
"$BT/zipalign" -f 4 "$WORK/app-unsigned.apk" "$WORK/app-aligned.apk"

echo "[6/7] apksigner"
KS="$ROOT/build/debug.keystore"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Sports Mobile, OU=Dev, O=SmartSportsArrange, L=Beijing, C=CN" >/dev/null 2>&1
fi
mkdir -p "$(dirname "$OUT")"
"$BT/apksigner" sign --ks "$KS" --ks-key-alias androiddebugkey \
  --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$OUT" "$WORK/app-aligned.apk"

echo "[7/7] 校验"
"$BT/apksigner" verify --verbose "$OUT" | head -5
"$BT/aapt" dump badging "$OUT" | grep -E "^(package|application-label|sdkVersion|targetSdkVersion|launchable-activity):" || true
ls -lh "$OUT"
