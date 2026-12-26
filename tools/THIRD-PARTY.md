# Componenti di terze parti inclusi in Lieve Studio

Lieve Studio esegue questi programmi come processi separati; non sono collegati al codice dell'app.

## FFmpeg / FFprobe 9.1 (con x265)

- Licenza: **GNU GPL v3** (build "GPL" che include libx265, anch'essa GPL). Testo: `FFmpeg-GPL-3.0.txt`.
- macOS (x86_64, arm64): build statiche di Martin Riedl — https://ffmpeg.martin-riedl.de
  (script di build pubblici: https://git.martin-riedl.de/ffmpeg/build-script).
- Windows x64: build statiche di BtbN — https://github.com/BtbN/FFmpeg-Builds
- Codice sorgente FFmpeg: https://ffmpeg.org/download.html — x265: https://bitbucket.org/multicoreware/x265_git
- Per rispettare la GPL, chi distribuisce l'app deve rendere disponibile il sorgente corrispondente
  ai binari distribuiti (anche tramite offerta scritta o copia dei sorgenti accanto al pacchetto).

## ExifTool 13.70

- Autore: Phil Harvey — https://exiftool.org
- Licenza: stessa di Perl (**Artistic License** o **GNU GPL**, a scelta).
- macOS: distribuzione Perl (`exiftool` + `lib/`) eseguita con `/usr/bin/perl` di sistema.
- Windows: build ufficiale `exiftool.exe` con `exiftool_files/` (include un runtime Perl).

## jpegli 0.11.2 (cjpegli, djpegli)

- Progetto: libjxl — https://github.com/libjxl/libjxl (versione v0.11.2, l'ultima che include cjpegli).
- Licenza: **BSD a 3 clausole**. Testi, incluse le librerie collegate (brotli, highway, skcms, libjpeg-turbo,
  libpng, zlib): cartella `jpegli/`.
- Windows x64: binari ufficiali. macOS (x86_64, arm64): compilati dallo stesso sorgente con `tools/build-jpegli.sh`.

## oxipng 10.2.1

- Progetto: https://github.com/oxipng/oxipng — binari ufficiali per ogni sistema.
- Licenza: **MIT**. Testo: cartella `oxipng/`.
