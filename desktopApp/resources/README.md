# Strumenti inclusi nel pacchetto

**Installazione automatica:** `tools/fetch-tools.sh` (oppure `tools/fetch-tools.sh macos-x64`)
scarica FFmpeg/FFprobe 9.1 GPL con libx265, ExifTool 13.70, oxipng 10.2.1 e, per Windows, jpegli
(cjpegli/djpegli di libjxl 0.11.2); verifica gli SHA-256 fissati e li copia qui insieme alle licenze
(`common/licenses`). Per macOS libjxl non pubblica binari: `tools/build-jpegli.sh` compila la stessa
versione dai sorgenti ufficiali (servono git, cmake e ninja; circa 300 file per CPU). Prova del pacchetto con i soli strumenti inclusi:
`./gradlew :desktopApp:test -Plieve.fixture=<cartella> -Plieve.resourcesDir="<app>/Contents/app/resources"`.

Lieve Studio usa **solo** gli strumenti presenti nelle risorse dell'app, mai quelli del `PATH`
(handoff §10). Compose copia `common/` più la cartella del sistema/CPU di build dentro
`compose.application.resources.dir`; `ToolLocator` cerca in `<resources>/tools`.

```
resources/
  macos-x64/tools/      ffmpeg, ffprobe, exiftool/exiftool (+ exiftool/lib),
                        cjpegli, djpegli, oxipng                            ← DMG Intel
  macos-arm64/tools/    ffmpeg, ffprobe, exiftool/exiftool (+ exiftool/lib),
                        cjpegli, djpegli, oxipng                            ← DMG Apple Silicon
  windows-x64/tools/    ffmpeg.exe, ffprobe.exe, exiftool.exe (+ exiftool_files/),
                        cjpegli.exe, djpegli.exe, oxipng.exe                ← MSI
```

Requisiti per ogni build:

- **FFmpeg/FFprobe** con `libx265` e encoder `aac`, statici o con le librerie accanto.
  Su macOS: binari per la stessa CPU del DMG, `chmod +x`, firmati con lo stesso Developer ID
  dell'app (hardened runtime) prima della notarizzazione.
- **ExifTool**: su macOS la distribuzione Perl (`exiftool` + `lib/`) eseguita con `/usr/bin/perl`
  di sistema; su Windows la build ufficiale `exiftool.exe` con `exiftool_files/`.
- Allegare licenze e sorgenti richiesti (FFmpeg GPL con x265, ExifTool Artistic/GPL) in
  `common/licenses/`.

Le build DMG/MSI vanno fatte sul sistema e sulla CPU di destinazione (Compose non fa cross-build).
Per lo sviluppo, `lieve.devTools=/percorso` in `local.properties` serve solo per gli strumenti che mancano in queste cartelle.
