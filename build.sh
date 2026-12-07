#!/bin/bash
# Сборка APK без Gradle: aapt2 + javac + d8 + zipalign + apksigner
set -euo pipefail

# Пути можно переопределить переменными окружения; значения по умолчанию —
# для этой машины, где JDK и SDK распакованы в /workspace/tools.
JAVA_HOME="${JAVA_HOME:-/workspace/tools/jdk}"
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/workspace/tools/android-sdk}}"
BT="$SDK/build-tools/34.0.0"
AJ="$SDK/platforms/android-34/android.jar"
APP=$(cd "$(dirname "$0")" && pwd)
OUT="$APP/build"
KS="${DSH_KEYSTORE:-$APP/keystore/dsh-release.jks}"
KS_PASS_FILE="$APP/keystore/password.txt"
APPINFO="$APP/src/ru/serv2026/dsh/AppInfo.java"
VERSION_NAME=$(sed -n 's/.*VERSION_NAME = "\(.*\)";/\1/p' "$APPINFO")
VERSION_CODE=$(sed -n 's/.*VERSION_CODE = \([0-9]*\);/\1/p' "$APPINFO")

[ -x "$JAVA_HOME/bin/javac" ] || { echo "!! нет JDK в $JAVA_HOME — задайте JAVA_HOME"; exit 1; }
[ -f "$AJ" ] || { echo "!! нет Android SDK в $SDK — задайте ANDROID_HOME"; exit 1; }

# Пароль ключа: сначала DSH_KS_PASS, потом keystore/password.txt, иначе новый
# случайный (не публикуется — keystore/ в .gitignore).
if [ -n "${DSH_KS_PASS:-}" ]; then
  KS_PASS="$DSH_KS_PASS"
elif [ -f "$KS_PASS_FILE" ]; then
  KS_PASS=$(cat "$KS_PASS_FILE")
else
  mkdir -p "$(dirname "$KS")"
  KS_PASS=$(head -c 32 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)
  printf %s "$KS_PASS" > "$KS_PASS_FILE"
  chmod 600 "$KS_PASS_FILE"
fi

rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== aapt2 compile =="
"$BT/aapt2" compile --dir "$APP/res" -o "$OUT/res/resources.zip"

echo "== aapt2 link =="
"$BT/aapt2" link \
  -o "$OUT/app-unsigned.apk" \
  -I "$AJ" \
  --manifest "$APP/AndroidManifest.xml" \
  -R "$OUT/res/resources.zip" \
  --java "$OUT/gen" \
  --min-sdk-version 24 \
  --target-sdk-version 34 \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  --auto-add-overlay

echo "== javac =="
find "$APP/src" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
if ! javac -nowarn -source 8 -target 8 -bootclasspath "$AJ" -classpath "$AJ" \
  -encoding UTF-8 -d "$OUT/classes" @"$OUT/sources.txt" > "$OUT/javac.log" 2>&1; then
  grep -v "bootstrap class path" "$OUT/javac.log" || true
  echo "!! javac упал — APK не собираем"
  exit 1
fi

echo "== d8 =="
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --release --min-api 24 --lib "$AJ" --output "$OUT/dex" @"$OUT/classes.txt"

echo "== упаковка dex =="
python3 - "$OUT" <<'PY'
import sys, zipfile, os, shutil
out = sys.argv[1]
src = os.path.join(out, "app-unsigned.apk")
dst = os.path.join(out, "app-with-dex.apk")
shutil.copyfile(src, dst)
with zipfile.ZipFile(dst, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(os.path.join(out, "dex", "classes.dex"), "classes.dex")
PY

echo "== zipalign =="
"$BT/zipalign" -f -p 4 "$OUT/app-with-dex.apk" "$OUT/app-aligned.apk"

if [ ! -f "$KS" ]; then
  echo "== генерация ключа подписи =="
  keytool -genkeypair -keystore "$KS" -storetype PKCS12 \
    -alias dsh -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=DSH, O=serv2026, C=RU"
fi

echo "== подпись =="
"$BT/apksigner" sign --ks "$KS" \
  --ks-pass "pass:$KS_PASS" \
  --key-pass "pass:$KS_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT/dsh-$VERSION_NAME.apk" "$OUT/app-aligned.apk"

echo "== проверка =="
"$BT/apksigner" verify --print-certs "$OUT/dsh-$VERSION_NAME.apk" > "$OUT/verify.txt" 2>&1 || true
head -6 "$OUT/verify.txt"
"$BT/aapt2" dump badging "$OUT/dsh-$VERSION_NAME.apk" > "$OUT/badging.txt" 2>&1 || true
head -8 "$OUT/badging.txt"
ls -la "$OUT/dsh-$VERSION_NAME.apk"
