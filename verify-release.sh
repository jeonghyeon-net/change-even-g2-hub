#!/usr/bin/env bash
# Local release build; never create keys in the source tree or upload them.
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME}" "${JAVA_HOME:?Set JAVA_HOME}" "${G2_SIGNING_DIR:?Set private signing directory}"
tools="$ANDROID_HOME/build-tools/36.0.0"
./gradlew assembleRelease testDebugUnitTest lintRelease
out=app/build/outputs/apk/release
apk="$out/Whale-G2-lab.apk"
"$tools/zipalign" -c -P 16 4 "$out/app-release-unsigned.apk"
"$tools/apksigner" sign --ks "$G2_SIGNING_DIR/lab.p12" --ks-key-alias hub \
  --ks-pass "file:$G2_SIGNING_DIR/password" --out "$apk" "$out/app-release-unsigned.apk"
"$tools/apksigner" verify --verbose --print-certs "$apk"
python3 - "$apk" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as apk:
    entries=set(apk.namelist())
    required={'assets/liblc3.txt','lib/arm64-v8a/libg2audio.so','lib/x86_64/libg2audio.so'}
    if required-entries: raise SystemExit(f'Missing: {required-entries}')
    if any(n.endswith(('.p12','.keystore','.jks','.env')) for n in entries): raise SystemExit('Unexpected secret file')
PY
(cd "$out" && sha256sum Whale-G2-lab.apk | tee SHA256SUMS)
