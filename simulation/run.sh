#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
if [[ -z ${JAVA_HOME:-} ]]; then
  JAVA_HOME=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
fi
out=$(mktemp -d /tmp/g2-sim.XXXXXXXX)
cleanup() {
  if [[ $out == /tmp/g2-sim.???????? && $(realpath "$out") == "$out" ]]; then
    rm -rf -- "${out:?}"
  fi
}
trap cleanup EXIT
cpp=app/src/main/cpp
j=app/src/main/java/net/jeonghyeon/g2
cc -O2 -ffast-math -shared -fPIC -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
  -I"$cpp/liblc3/include" -I"$cpp/liblc3/src" "$cpp/audio.c" "$cpp"/liblc3/src/*.c -lm -o "$out/libg2audio.so"
"$JAVA_HOME/bin/javac" --release 17 -encoding UTF-8 -d "$out" \
  simulation/android/*/*.java simulation/*.java \
  "$j"/{HubService,G2Frames,G2Protocol,ReplyBuffer,AudioCapture,AudioLc3}.java
"$JAVA_HOME/bin/java" -ea -Xcheck:jni -Djava.library.path="$out" -cp "$out" net.jeonghyeon.g2.HubSimulation
