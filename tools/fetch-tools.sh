#!/bin/bash
# Scarica, verifica (SHA-256) e installa FFmpeg/FFprobe (GPL, con libx265) ed ExifTool
# nelle risorse dell'app: desktopApp/resources/<target>/tools. L'app non usa mai il PATH.
# Per le foto aggiunge jpegli (cjpegli/djpegli) e oxipng.
#
# Uso:  tools/fetch-tools.sh [macos-x64|macos-arm64|windows-x64|all]   (predefinito: all)
# Richiede: bash, curl, shasum, unzip, tar. I target macOS richiedono un Mac con git, cmake e ninja
# (jpegli si compila dai sorgenti, vedi tools/build-jpegli.sh); windows-x64 funziona anche da Linux.
#
# Versioni fissate: per aggiornarle cambiare URL e SHA-256 insieme, poi rieseguire i test.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
RES="$ROOT/desktopApp/resources"
CACHE="${LIEVE_TOOLS_CACHE:-$ROOT/build/tools-cache}"
mkdir -p "$CACHE"

FFMPEG_VERSION="9.1"
EXIFTOOL_VERSION="13.70"

# FFmpeg macOS: build statiche GPL di Martin Riedl (https://ffmpeg.martin-riedl.de), minimo macOS 12.0.
MAC_X64_BASE="https://ffmpeg.martin-riedl.de/download/macos/amd64/1795212433_9.1"
MAC_X64_FFMPEG_SHA="35b3d82cccc2c1d644d49d15f5e57eb913a08ef68f798042c90eecec62c51f1e"
MAC_X64_FFPROBE_SHA="41ca7b7cba7992e33f1da3f1bf54db8ec103a4d387b1bfac3162062e8b1074ad"
MAC_ARM_BASE="https://ffmpeg.martin-riedl.de/download/macos/arm64/1795207104_9.1"
MAC_ARM_FFMPEG_SHA="1f66e9a690a7f1c9e60b012379f8869c11818d1797f45b21dbb2f2564ba61ae1"
MAC_ARM_FFPROBE_SHA="6ef2df5f575042923a28537ab37adf936f28bf3e7b85de23a1447ed447ec1dbd"

# FFmpeg Windows: build statiche GPL di BtbN (https://github.com/BtbN/FFmpeg-Builds).
# Le autobuild datate vengono rimosse dopo qualche settimana: se il download dà 404,
# scegliere una release recente "win64-gpl-9.1" e aggiornare URL e SHA-256 (checksums.sha256 della release).
WIN_FFMPEG_URL="https://github.com/BtbN/FFmpeg-Builds/releases/download/autobuild-2026-12-22-12-44/ffmpeg-n9.1-55-g7b14643730-win64-gpl-9.1.zip"
WIN_FFMPEG_SHA="09f222b108e971bc9da1b045fb288b42067df26727a74ca68e6897b4a14357bd"

# ExifTool di Phil Harvey (SHA-256 da https://exiftool.org/checksums.txt), mirror SourceForge ufficiale.
EXIF_MAC_URL="https://sourceforge.net/projects/exiftool/files/Image-ExifTool-$EXIFTOOL_VERSION.tar.gz/download"
EXIF_MAC_SHA="ccbdf91d0d1ce9e2178f543eade27fc68353b9ee9f69f153d97506a4705484b9"
EXIF_WIN_URL="https://sourceforge.net/projects/exiftool/files/exiftool-${EXIFTOOL_VERSION}_64.zip/download"
EXIF_WIN_SHA="e57d6ad01bbfe958f42fecdf9d5ff9aaa8ab6307910fc7a9fef0a34454fabd77"

# jpegli da libjxl: 0.11.2 è l'ultima versione che include cjpegli. Stessa versione in build-jpegli.sh.
JXL_VERSION="0.11.2"
JXL_WIN_URL="https://github.com/libjxl/libjxl/releases/download/v$JXL_VERSION/jxl-x64-windows-static.zip"
JXL_WIN_SHA="97dc815bdd99ba243d8502050357342cf649251a5df069f8c3daee6828cbe0ce"

# oxipng: binari ufficiali (https://github.com/oxipng/oxipng).
OXIPNG_VERSION="10.2.1"
OXIPNG_BASE="https://github.com/oxipng/oxipng/releases/download/v$OXIPNG_VERSION/oxipng-$OXIPNG_VERSION"
OXIPNG_X64_SHA="111883bbe42b25e01cb1ca41f39f8094e4830b173f0e42be342ecc4ca48f3131"
OXIPNG_ARM_SHA="7039fcfc78e8aa1ed2b57d848057a0296f082e92b3e1807ac65402d10d926764"
OXIPNG_WIN_SHA="7e940f83ee46874b73f53031f96a15834cb70b220af27391fb06fe7b4dd798e1"

fetch() { # url sha256 nome-file → percorso in cache verificato
    local url="$1" sha="$2" out="$CACHE/$3"
    if [ ! -f "$out" ] || [ "$(shasum -a 256 "$out" | awk '{print $1}')" != "$sha" ]; then
        echo "  scarico $3" >&2
        curl -fL --retry 3 -o "$out.part" "$url"
        mv "$out.part" "$out"
    fi
    local got; got="$(shasum -a 256 "$out" | awk '{print $1}')"
    if [ "$got" != "$sha" ]; then
        echo "ERRORE: SHA-256 di $3 non corrisponde (atteso $sha, ottenuto $got)" >&2
        rm -f "$out"; exit 1
    fi
    echo "$out"
}

# Alcuni archivi (ExifTool per Windows) contengono file in sola lettura: si rendono scrivibili prima di rimuoverli.
remove_dir() { [ -e "$1" ] || return 0; chmod -R u+w "$1" 2>/dev/null || true; rm -rf "$1"; }
fresh_tools_dir() { local d="$RES/$1/tools"; remove_dir "$d"; mkdir -p "$d"; echo "$d"; }

install_exiftool_perl() { # cartella tools di destinazione
    local tgz work
    tgz="$(fetch "$EXIF_MAC_URL" "$EXIF_MAC_SHA" "Image-ExifTool-$EXIFTOOL_VERSION.tar.gz")"
    work="$(mktemp -d)"; tar -xzf "$tgz" -C "$work"
    mkdir -p "$1/exiftool"
    cp "$work/Image-ExifTool-$EXIFTOOL_VERSION/exiftool" "$1/exiftool/exiftool"
    cp -R "$work/Image-ExifTool-$EXIFTOOL_VERSION/lib" "$1/exiftool/lib"
    chmod 755 "$1/exiftool/exiftool"
    remove_dir "$work"
}

install_photo_mac() { # target cartella-tools cpu-oxipng sha-oxipng
    local tgz work
    "$ROOT/tools/build-jpegli.sh" "$1" "$2"
    tgz="$(fetch "$OXIPNG_BASE-$3.tar.gz" "$4" "oxipng-$OXIPNG_VERSION-$3.tar.gz")"
    work="$(mktemp -d)"; tar -xzf "$tgz" -C "$work"
    cp "$work"/*/oxipng "$2/oxipng"; chmod 755 "$2/oxipng"
    remove_dir "$work"
}

install_photo_windows() { # cartella tools
    local zip work
    zip="$(fetch "$JXL_WIN_URL" "$JXL_WIN_SHA" "jxl-$JXL_VERSION-x64-windows-static.zip")"
    unzip -q -o -j "$zip" bin/cjpegli.exe bin/djpegli.exe -d "$1"
    zip="$(fetch "$OXIPNG_BASE-x86_64-pc-windows-msvc.zip" "$OXIPNG_WIN_SHA" "oxipng-$OXIPNG_VERSION-windows.zip")"
    work="$(mktemp -d)"; unzip -q -o "$zip" -d "$work"
    find "$work" -name oxipng.exe -exec cp {} "$1/oxipng.exe" \;
    remove_dir "$work"
}

install_mac() { # target base sha-ffmpeg sha-ffprobe cpu-oxipng sha-oxipng
    local target="$1" base="$2" d zip
    echo "== $target"
    d="$(fresh_tools_dir "$target")"
    zip="$(fetch "$base/ffmpeg.zip" "$3" "$target-ffmpeg-$FFMPEG_VERSION.zip")";  unzip -q -o "$zip" ffmpeg -d "$d"
    zip="$(fetch "$base/ffprobe.zip" "$4" "$target-ffprobe-$FFMPEG_VERSION.zip")"; unzip -q -o "$zip" ffprobe -d "$d"
    chmod 755 "$d/ffmpeg" "$d/ffprobe"
    # I file scaricati non devono portare la quarantena di Gatekeeper dentro il pacchetto.
    command -v xattr >/dev/null && xattr -cr "$d" 2>/dev/null || true
    install_exiftool_perl "$d"
    install_photo_mac "$target" "$d" "$5" "$6"
}

install_windows() {
    local d zip work
    echo "== windows-x64"
    d="$(fresh_tools_dir windows-x64)"
    zip="$(fetch "$WIN_FFMPEG_URL" "$WIN_FFMPEG_SHA" "windows-x64-ffmpeg-$FFMPEG_VERSION.zip")"
    work="$(mktemp -d)"; unzip -q -o "$zip" -d "$work"
    cp "$work"/*/bin/ffmpeg.exe "$work"/*/bin/ffprobe.exe "$d/"
    remove_dir "$work"
    zip="$(fetch "$EXIF_WIN_URL" "$EXIF_WIN_SHA" "exiftool-${EXIFTOOL_VERSION}_64.zip")"
    work="$(mktemp -d)"; unzip -q -o "$zip" -d "$work"
    # La build ufficiale va rinominata da "exiftool(-k).exe" a "exiftool.exe" (niente pausa finale).
    cp "$work"/exiftool-*/"exiftool(-k).exe" "$d/exiftool.exe"
    cp -R "$work"/exiftool-*/exiftool_files "$d/exiftool_files"
    chmod -R u+w "$d/exiftool_files"
    remove_dir "$work"
    install_photo_windows "$d"
}

install_licenses() {
    local d="$RES/common/licenses" zip work
    mkdir -p "$d"
    zip="$(fetch "$WIN_FFMPEG_URL" "$WIN_FFMPEG_SHA" "windows-x64-ffmpeg-$FFMPEG_VERSION.zip")"
    work="$(mktemp -d)"; unzip -q -o "$zip" '*/LICENSE.txt' -d "$work"
    cp "$work"/*/LICENSE.txt "$d/FFmpeg-GPL-3.0.txt"
    remove_dir "$work"
    zip="$(fetch "$JXL_WIN_URL" "$JXL_WIN_SHA" "jxl-$JXL_VERSION-x64-windows-static.zip")"
    unzip -q -o -j "$zip" 'bin/LICENSE.*' -d "$d/jpegli"
    zip="$(fetch "$OXIPNG_BASE-x86_64-pc-windows-msvc.zip" "$OXIPNG_WIN_SHA" "oxipng-$OXIPNG_VERSION-windows.zip")"
    unzip -q -o -j "$zip" '*LICENSE*' -d "$d/oxipng"
    cp "$ROOT/tools/THIRD-PARTY.md" "$d/THIRD-PARTY.md"
}

TARGET="${1:-all}"
case "$TARGET" in
    macos-x64)   install_mac macos-x64 "$MAC_X64_BASE" "$MAC_X64_FFMPEG_SHA" "$MAC_X64_FFPROBE_SHA" x86_64-apple-darwin "$OXIPNG_X64_SHA" ;;
    macos-arm64) install_mac macos-arm64 "$MAC_ARM_BASE" "$MAC_ARM_FFMPEG_SHA" "$MAC_ARM_FFPROBE_SHA" aarch64-apple-darwin "$OXIPNG_ARM_SHA" ;;
    windows-x64) install_windows ;;
    all)
        install_mac macos-x64 "$MAC_X64_BASE" "$MAC_X64_FFMPEG_SHA" "$MAC_X64_FFPROBE_SHA" x86_64-apple-darwin "$OXIPNG_X64_SHA"
        install_mac macos-arm64 "$MAC_ARM_BASE" "$MAC_ARM_FFMPEG_SHA" "$MAC_ARM_FFPROBE_SHA" aarch64-apple-darwin "$OXIPNG_ARM_SHA"
        install_windows ;;
    *) echo "Target sconosciuto: $TARGET (macos-x64|macos-arm64|windows-x64|all)" >&2; exit 2 ;;
esac
install_licenses
echo "Fatto. Strumenti in $RES/<target>/tools"
