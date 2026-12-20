#!/bin/bash
# Build the APK on the phone, using the same SDK/tools and key as the Buddy android-app skill.
set -euo pipefail
P=$(cd "$(dirname "$0")" && pwd)
SDK_JAR=${SDK_JAR:-$HOME/android-sdk/android-36/android.jar}
KEYDIR=$HOME/.buddy/keys
OUT=$P/build

prop() { [ -f "$P/app.properties" ] && sed -n "s/^$1=//p" "$P/app.properties" | head -1 || true; }
VCODE=$(prop versionCode); VCODE=${VCODE:-1}
VNAME=$(prop versionName); VNAME=${VNAME:-1.0}
MINSDK=$(prop minSdk); MINSDK=${MINSDK:-29}

[ -f "$SDK_JAR" ] || { echo "android.jar missing at $SDK_JAR" >&2; exit 1; }
for t in javac d8 aapt2 apksigner keytool python3 unzip; do
  command -v "$t" >/dev/null || { echo "$t missing" >&2; exit 1; }
done

rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/extra" "$OUT/dex"

echo "1/6 Resources + assets"
RES=()
if [ -d "$P/res" ] && [ -n "$(ls -A "$P/res" 2>/dev/null)" ]; then
  aapt2 compile --dir "$P/res" -o "$OUT/res.zip"
  RES=("$OUT/res.zip")
fi
ASSETS=()
[ -d "$P/assets" ] && ASSETS=(-A "$P/assets")
aapt2 link -I "$SDK_JAR" --manifest "$P/AndroidManifest.xml" \
  --min-sdk-version "$MINSDK" --target-sdk-version 36 \
  --version-code "$VCODE" --version-name "$VNAME" \
  "${ASSETS[@]}" --java "$OUT/gen" -o "$OUT/base.apk" "${RES[@]}"

echo "2/6 Libraries"
CP="$SDK_JAR"
for jar in "$P"/libs/*.jar; do
  CP="$CP:$jar"
  unzip -q -o "$jar" -d "$OUT/extra"
done

echo "3/6 Java"
javac --release 8 -classpath "$CP" -Xlint:-options -encoding UTF-8 -nowarn \
  -d "$OUT/classes" $(find "$P/java" "$OUT/gen" -name '*.java')

echo "4/6 Dex"
d8 --release --min-api "$MINSDK" --lib "$SDK_JAR" --output "$OUT/dex" \
  $(find "$OUT/classes" "$OUT/extra" -name '*.class')

echo "5/6 Package"
python3 - "$OUT/base.apk" "$OUT/dex/classes.dex" "$OUT/aligned.apk" <<'EOF'
import sys, zipfile
src, dex, dst = sys.argv[1:]
with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w") as zout:
    entries = [(i, zin.read(i.filename)) for i in zin.infolist()]
    info = zipfile.ZipInfo("classes.dex")
    entries.append((info, open(dex, "rb").read()))
    for info, data in entries:
        out = zipfile.ZipInfo(info.filename, date_time=info.date_time)
        out.compress_type = info.compress_type if info.filename != "classes.dex" else zipfile.ZIP_DEFLATED
        out.external_attr = info.external_attr
        if out.compress_type == zipfile.ZIP_STORED:
            start = zout.fp.tell() + 30 + len(out.filename.encode())
            out.extra = b"\0" * ((-start) % 4)
        zout.writestr(out, data)
EOF

echo "6/6 Sign"
if [ ! -f "$KEYDIR/apps.jks" ]; then
  mkdir -p "$KEYDIR"; chmod 700 "$KEYDIR"
  head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24 > "$KEYDIR/password"
  chmod 600 "$KEYDIR/password"
  keytool -genkeypair -keystore "$KEYDIR/apps.jks" -alias apps -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$(cat "$KEYDIR/password")" -keypass "$(cat "$KEYDIR/password")" -dname "CN=Buddy apps" >/dev/null 2>&1
fi
apksigner sign --ks "$KEYDIR/apps.jks" --ks-key-alias apps --ks-pass "file:$KEYDIR/password" \
  --out "$OUT/app.apk" "$OUT/aligned.apk"
apksigner verify "$OUT/app.apk"
ls -lh "$OUT/app.apk"
