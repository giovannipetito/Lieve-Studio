#!/bin/bash
# Compila cjpegli e djpegli (jpegli, da libjxl) per macOS. libjxl pubblica i binari solo per
# Windows e Linux: qui si parte dagli stessi sorgenti ufficiali della versione usata per Windows.
#
# Uso:  tools/build-jpegli.sh <macos-x64|macos-arm64> <cartella di destinazione>
# Richiede: Xcode Command Line Tools, git, cmake, ninja. Si può compilare per l'altra CPU.
# Dipendenze del sorgente fissate dai sottomoduli git del commit indicato.
set -euo pipefail

VERSION="0.11.2"
COMMIT="332feb17d17311c748445f7ee75c4fb55cc38530"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="${LIEVE_TOOLS_CACHE:-$ROOT/build/tools-cache}/libjxl-$VERSION"

case "${1:-}" in
    macos-x64) ARCH=x86_64 ;;
    macos-arm64) ARCH=arm64 ;;
    *) echo "Uso: $0 <macos-x64|macos-arm64> <destinazione>" >&2; exit 2 ;;
esac
DEST="${2:?cartella di destinazione mancante}"
OUT="$WORK/$ARCH"

if [ ! -x "$OUT/tools/cjpegli" ] || [ ! -x "$OUT/tools/djpegli" ]; then
    if [ ! -d "$WORK/src/.git" ]; then
        mkdir -p "$WORK"
        git -c advice.detachedHead=false clone -q --depth 1 --branch "v$VERSION" https://github.com/libjxl/libjxl.git "$WORK/src"
    fi
    if [ "$(git -C "$WORK/src" rev-parse HEAD)" != "$COMMIT" ]; then
        echo "ERRORE: il sorgente di libjxl $VERSION non corrisponde al commit atteso" >&2; exit 1
    fi
    for m in brotli highway skcms libjpeg-turbo libpng zlib; do
        git -C "$WORK/src" submodule update -q --init --depth 1 "third_party/$m"
    done
    # libjxl cerca qui la configurazione di libpng: è quella predefinita, fornita da libpng stessa.
    cp "$WORK/src/third_party/libpng/scripts/pnglibconf.h.prebuilt" "$WORK/src/third_party/libpng/pnglibconf.h"
    # Librerie statiche e SDK esplicito: nessuna libreria o intestazione di Homebrew, solo macOS.
    off=""
    for o in BUILD_SHARED_LIBS BUILD_TESTING JPEGXL_ENABLE_BENCHMARK JPEGXL_ENABLE_EXAMPLES JPEGXL_ENABLE_MANPAGES \
        JPEGXL_ENABLE_DOXYGEN JPEGXL_ENABLE_OPENEXR JPEGXL_ENABLE_SJPEG JPEGXL_ENABLE_PLUGINS JPEGXL_ENABLE_JNI \
        JPEGXL_ENABLE_TCMALLOC; do off="$off -D$o=OFF"; done
    # shellcheck disable=SC2086
    cmake -S "$WORK/src" -B "$OUT" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_OSX_DEPLOYMENT_TARGET=12.0 -DCMAKE_OSX_SYSROOT="$(xcrun --show-sdk-path)" \
        -DCMAKE_OSX_ARCHITECTURES="$ARCH" -DCMAKE_SYSTEM_NAME=Darwin -DCMAKE_SYSTEM_PROCESSOR="$ARCH" \
        -DJPEGXL_BUNDLE_LIBPNG=ON -DJPEGXL_ENABLE_TOOLS=ON -DJPEGXL_ENABLE_DEVTOOLS="${LIEVE_JXL_DEVTOOLS:-OFF}" \
        -DCMAKE_DISABLE_FIND_PACKAGE_GIF=ON -DCMAKE_DISABLE_FIND_PACKAGE_JPEG=ON $off > "$WORK/$ARCH-cmake.log" 2>&1 \
        || { tail -20 "$WORK/$ARCH-cmake.log" >&2; exit 1; }
    nice ninja -C "$OUT" -j3 cjpegli djpegli > "$WORK/$ARCH-build.log" 2>&1 || { tail -30 "$WORK/$ARCH-build.log" >&2; exit 1; }
    if otool -L "$OUT/tools/cjpegli" "$OUT/tools/djpegli" | grep -q '/usr/local\|/opt/'; then
        echo "ERRORE: jpegli dipende da librerie esterne a macOS" >&2; exit 1
    fi
fi
for t in cjpegli djpegli; do
    cp "$OUT/tools/$t" "$DEST/$t"
    strip "$DEST/$t"
    # Su Apple Silicon ogni eseguibile deve avere almeno una firma locale; strip la invalida.
    codesign --force --sign - "$DEST/$t"
    chmod 755 "$DEST/$t"
done
