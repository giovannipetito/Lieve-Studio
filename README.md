# Lieve Studio

*Organizza. Ricorda. Riduci.*

App desktop per macOS (12 Monterey o successivo, Intel e Apple Silicon) e Windows 11 x64 che,
su una cartella di foto e video:

- **Rinomina** i file con numeri progressivi nell'ordine scelto (nome, data di creazione, modifica o acquisizione),
  con riordino manuale e ripristino dei nomi e dell'ordine originali;
- **Converte** in JPG le foto HEIC, HEIF e PNG (anche i PNG, WebP e HEIC con estensione .jpg) e in MP4 i video MOV e M4V scelti in tabella (originali nel Cestino): i video
  H.264 e HEVC cambiano contenitore senza ricodificare le immagini;
- **Comprime** foto e video scelti in tabella: il file compresso prende il nome dell'originale, che va nel Cestino:
  JPEG con jpegli (4:4:4, stessa risoluzione), PNG senza perdita con oxipng, video in HEVC (CRF 26,
  preset Medium o Slow). Data, posizione e gli altri metadati restano; HEIC, HEIF e file con un risparmio sotto il 10% non cambiano;
- **imposta Date e orari** nei metadati (data + ora + numero del file in minuti, o posizione in tabella se i nomi non sono tutti numerici,
  per intervalli o per tutti i file).

Interfaccia in italiano (predefinita) e inglese, tema chiaro e scuro: si scelgono dall'ingranaggio in alto
a destra e restano salvati.

Kotlin/JVM, Compose Multiplatform Desktop, Material 3, Koin, Clean Architecture.

## Moduli

| Modulo | Contenuto |
|---|---|
| `:domain` | Tipo dei testi bilingui (`Localized`) e regole pure: ordine naturale, piano di rinomina, regola delle date, nomi e avanzamento della compressione |
| `:strings` | Tutti i testi in italiano e inglese (`strings.xml`) come risorse Compose |
| `:application` | Porte, casi d'uso, coordinatore delle operazioni, rinomina a due fasi con registro di ripristino |
| `:infrastructure` | File system NIO, ExifTool, FFmpeg/FFprobe, jpegli/oxipng, registro su disco, miniature, preferenze |
| `:platform-desktop` | Selettore cartelle, Finder/Esplora file, appunti, cartelle dell'app |
| `:presentation` | Controller e stato immutabile della finestra e dei quattro tab |
| `:ui-desktop` | Composable, tema chiaro/scuro, token di design (`Theme.kt`), icone e logo |
| `:desktopApp` | Avvio, grafo Koin, finestra, pacchetti DMG/MSI |
| `:test-support` | Fake per i test (file system in memoria con errori iniettabili) |

## Requisiti

- JDK 17 o successivo (Gradle scarica il toolchain se manca).
- Per usare Rinominare non serve altro; Datare e Comprimere richiedono gli strumenti esterni (sotto).

## Strumenti esterni (FFmpeg, FFprobe, ExifTool, jpegli, oxipng)

L'app usa **solo** gli strumenti inclusi nelle proprie risorse, mai quelli installati nel sistema.
I binari (~730 MB) non sono nel repository: si scaricano e verificano (SHA-256 fissati) con

```bash
tools/fetch-tools.sh            # tutti: macos-x64, macos-arm64, windows-x64
tools/fetch-tools.sh macos-x64  # solo uno
```

Per i target macOS servono anche `git`, `cmake` e `ninja`: jpegli si compila dai sorgenti ufficiali
(`tools/build-jpegli.sh`), perché non esistono binari per Mac.

Vengono installati in `desktopApp/resources/<sistema-cpu>/tools` insieme alle licenze.
Dettagli in `desktopApp/resources/README.md`; licenze di terze parti in `tools/THIRD-PARTY.md`
(FFmpeg con x265 è GPL).

## Sviluppo

```bash
./gradlew :desktopApp:run                                   # avvio
./gradlew :desktopApp:run -Plieve.open=/percorso/cartella   # apre subito una cartella
./gradlew test                                              # test unitari
```

Avviata dai sorgenti (anche con Compose Hot Reload da Android Studio), l'app trova da sola gli
strumenti in `desktopApp/resources/<sistema-cpu>/tools`. In alternativa si può indicare una
cartella in `local.properties` con `lieve.devTools=/percorso` (solo in sviluppo, per gli strumenti che mancano nel progetto).

Test end-to-end su una **copia** di una cartella di prova e rendering delle schermate:

```bash
./gradlew :desktopApp:test -Plieve.fixture=/cartella/di/prova -Plieve.screenshots=/tmp/shots
# con i soli strumenti del pacchetto già costruito:
./gradlew :desktopApp:test -Plieve.fixture=/cartella/di/prova \
  -Plieve.resourcesDir="desktopApp/build/compose/binaries/main/app/Lieve Studio.app/Contents/app/resources"
```

## Testi e lingue

Tutti i testi per l'utente sono in due file, con le stesse chiavi:

- `strings/src/main/composeResources/values/strings.xml` (italiano, lingua predefinita)
- `strings/src/main/composeResources/values-en/strings.xml` (inglese)

Sono le risorse ufficiali di Compose Multiplatform: l'app legge i testi da questi file e il codice contiene solo
i riferimenti alle chiavi, quindi in Android Studio funzionano "Find Usages" e "Rename". Nelle schermate si scrive
`Res.string.cancel.localized()`; altrove `Res.string.compress_files.text(file)`, che resta un riferimento e si
traduce solo quando viene mostrato. Un valore per `%1$s` si passa come argomento. I test verificano che le due
lingue abbiano le stesse chiavi e gli stessi parametri.

## Pacchetti

```bash
tools/fetch-tools.sh
./gradlew :desktopApp:packageDmg   # su Mac: un DMG per la CPU del Mac che compila
./gradlew :desktopApp:packageMsi   # su Windows
```

Il DMG si trova in `desktopApp/build/compose/binaries/main/dmg/`. Non è firmato: al primo avvio
macOS lo blocca. Fino a Sonoma: clic destro sull'app → **Apri**. Da Sequoia: **Impostazioni di
Sistema → Privacy e sicurezza → Apri comunque**. Il DMG Intel funziona anche sui Mac Apple Silicon
tramite Rosetta, con compressione più lenta.

Le icone dell'app (`desktopApp/icons`) si rigenerano dal logo con `tools/icons/GenerateIcons.java`
(istruzioni nel file).
