#!/usr/bin/env bash
# Baut die llama.cpp-Bibliotheken aus den offiziellen Quellen (feste Version unten).
#   native/build.sh android   → app/src/main/jniLibs/arm64-v8a (braucht ANDROID_NDK_HOME, r28 oder neuer)
#   native/build.sh host      → native/out/libpixiellama.so für Tests auf dem Rechner (braucht JAVA_HOME)
set -euo pipefail
COMMIT=4ce0974e706b419540b3b3e94d08210963761654
HERE=$(cd "$(dirname "$0")" && pwd); ROOT=$(dirname "$HERE")
WORK=${PIXIE_NATIVE_WORK:-$HERE/work}; SRC=${LLAMA_SRC:-$WORK/llama.cpp}
if [ ! -d "$SRC/.git" ]; then
  mkdir -p "$SRC"; git -C "$SRC" init -q; git -C "$SRC" remote add origin https://github.com/ggml-org/llama.cpp
  git -C "$SRC" fetch -q --depth 1 origin $COMMIT; git -C "$SRC" checkout -q FETCH_HEAD
fi
[ "$(git -C "$SRC" rev-parse HEAD)" = "$COMMIT" ] || { echo "Falsche llama.cpp-Version in $SRC"; exit 1; }
one() { # Name, Zusatzoptionen …
  local name=$1; shift
  cmake -S "$HERE" -B "$WORK/$name" -G Ninja -DCMAKE_BUILD_TYPE=Release -DLLAMA_SRC="$SRC" -DOUT_NAME="$name" "$@" > "$WORK/$name.log"
  cmake --build "$WORK/$name" --target "$name" -j "$(nproc)" >> "$WORK/$name.log"
}
mkdir -p "$WORK"
case "${1:-android}" in
  android)
    A=(-DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static -DGGML_NATIVE=OFF)
    OUT="$ROOT/app/src/main/jniLibs/arm64-v8a"; mkdir -p "$OUT"
    one pixiellama "${A[@]}"                                                        # läuft auf jedem 64-Bit-ARM-Handy
    one pixiellama_fast "${A[@]}" -DGGML_CPU_ARM_ARCH=armv8.2-a+fp16+dotprod+i8mm   # neuere Prozessoren, deutlich schneller
    cp "$WORK"/pixiellama/libpixiellama.so "$WORK"/pixiellama_fast/libpixiellama_fast.so "$OUT/"; ls -la "$OUT" ;;
  host)
    one host_pixiellama -DJAVA_HOME="${JAVA_HOME:?}" -DGGML_NATIVE=ON
    mkdir -p "$HERE/out"; cp "$WORK/host_pixiellama/libhost_pixiellama.so" "$HERE/out/libpixiellama.so"; ls -la "$HERE/out" ;;
esac
