# Prova su TV di NOVITÀ e ordinamento delle categorie (liste M3U)

Procedura manuale per verificare su una **Android TV vera** il comportamento
descritto in `docs/M3U_NOVITA.md`: una lista M3U di prova, separata da quelle
reali, con date dichiarate (`tvg-published` / `tvg-added`), per controllare

1. la **baseline** (prima lettura: nessuna novità);
2. l'**aggiunta** di una voce e la sua comparsa in NOVITÀ;
3. l'**ordine diverso** fra la categoria e NOVITÀ;
4. la voce che **resta nella sua categoria**;
5. il **riavvio** (storico e ordinamento salvati);
6. tutto il percorso con il **telecomando** (D-pad, OK, Indietro, pressione lunga).

Le liste reali non vengono toccate: l'indirizzo della lista è un campo
**di compilazione** (`FVP_M3U_URL`), quindi l'APK di prova contiene solo la lista
di prova e non c'è nessuna schermata che possa modificare, aggiungere o
nascondere una lista reale.

---

## 0. Prima di iniziare: cosa serve

| Serve | Perché |
|---|---|
| Mac con Android Studio (JDK 17+) e `adb` | build e installazione |
| TV sulla **stessa LAN** del Mac, con **debug ADB via rete** attivo | installazione (`apps/android-tv/README.md` §3) |
| Un server HTTP locale per la lista di prova | la lista deve essere raggiungibile dalla TV |
| Il mock Xtream (`npm run mock:xtream:visual`) | l'app **richiede** un account Xtream per entrare nel catalogo |

### Due blocchi da conoscere prima di scegliere gli indirizzi

**Blocco 1 — la lista si sceglie alla compilazione.** In Impostazioni non
esiste un campo per aggiungere o modificare un indirizzo M3U: `FVP_M3U_URL` è un
`buildConfigField` di `apps/android-tv/app/build.gradle.kts`, letto una volta
all'avvio da `AppContainer`. Conseguenze pratiche:

- l'indirizzo va deciso **prima** della build e deve restare **lo stesso** per
  tutta la prova: l'identificativo della lista è `m3u_<hash(url)>`, quindi
  cambiare indirizzo (anche solo porta o nome file) crea **una lista nuova**,
  con una baseline nuova e nessuna novità;
- l'APK compilato con la lista di prova **non contiene** le liste reali, e
  viceversa;
- l'indirizzo resta leggibile estraendo l'APK: niente credenziali nell'URL.

**Blocco 2 — serve comunque l'account Xtream.** L'app apre
`BootingScreen` → `LoginScreen` e arriva al catalogo solo con credenziali
valide: una TV con la sola lista M3U non entra da nessuna parte. Per la prova si
usa il **mock Xtream** del repository (`demo` / `demo`), così non si tocca
nessun account reale e i preferiti/avanzamento creati durante il test restano
legati a `demo`, non alle credenziali vere.

---

## 1. Come si ottiene la build della PR #116

**Non esiste un APK da scaricare per la PR.** Il workflow `Android TV CI`
(`.github/workflows/android-tv-ci.yml`) esegue `testDebugUnitTest lintDebug` e
carica artefatti **solo quando qualcosa fallisce** (report di test e lint): non
produce né pubblica un APK installabile. Il workflow
`Android TV release` (`android-tv-release.yml`) pubblica invece un APK firmato in
`iFelice/felixvp-releases`, ma è il canale di **rilascio**: va usato solo per una
versione, non per provare una PR.

La build di prova si fa quindi **in locale**, sul branch della PR:

```bash
git fetch origin
git checkout arena/3949cc5b-xtreame-player
git pull --ff-only

cd apps/android-tv

# Un solo indirizzo, quello della lista di prova (vedi §2). Deve essere
# raggiungibile dalla TV, non "localhost".
FVP_M3U_URL="http://192.168.1.50:8080/test.m3u8" \
FVP_VERSION_NAME="0.1.0" \
./gradlew assembleDebug
```

APK prodotto: `apps/android-tv/app/build/outputs/apk/debug/app-debug.apk`.

Due dettagli utili:

- `FVP_VERSION_NAME` resta `0.1.0` (valore predefinito): la build locale è una
  build di **debug**, e l'app considera le build di debug come "aggiornabili"
  (`AppContainer` passa `BuildConfig.DEBUG` a `UpdateChecker`). In
  **Impostazioni › App** può quindi comparire il pulsante **"Aggiorna"**:
  durante la prova **non premerlo**, scaricherebbe l'APK di release, che ha una
  firma diversa e non si installa sopra (vedi §1.2);
- la build è **debuggable**: `adb shell run-as it.felixvision.tv` funziona, quindi
  si possono leggere i file dello storico (§5).

### 1.1 Se la TV ha già l'app installata: l'installazione la sostituisce?

`applicationId` è `it.felixvision.tv` **sia per la debug sia per la release**
(`apps/android-tv/app/build.gradle.kts`). Quindi:

| Situazione sulla TV | `adb install -r app-debug.apk` | Cosa succede ai dati |
|---|---|---|
| app installata da `felixvp-releases` (release firmata) | **fallisce**: `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | niente: l'app resta com'è |
| app installata da una build debug (stessa chiave di debug del Mac) | aggiorna in place | **conservati** (DataStore e `filesDir` restano) |
| app non installata | installa | prima installazione |

Quindi, **nella pratica**, sulla TV di casa (release) la build di prova **non
può sostituire** l'app: le firme non coincidono e Android rifiuta
l'aggiornamento. Le due strade sono:

1. **Disinstallare prima** (la strada usata qui, §1.2) — accettando che
   **i dati dell'app vengono cancellati**;
2. installare su una TV/emulatore senza l'app, così non si tocca nulla di
   esistente.

### 1.2 Cosa si perde disinstallando (e cosa no)

`adb uninstall it.felixvision.tv` rimuove `filesDir` e i DataStore dell'app:

| Dato | Dove | Dopo la disinstallazione |
|---|---|---|
| credenziali Xtream, account, liste | `filesDir/fvp_credentials.preferences_pb` (cifrati AES-GCM con la chiave del Keystore) | **perse**: si rifà l'accesso |
| preferiti | `filesDir/fvp_favorites.preferences_pb` | **persi** (la chiave interna dipende da server+utente) |
| avanzamento di visione | `filesDir/fvp_progress.preferences_pb`, `fvp_continue_watching.preferences_pb` | **perso** |
| "I miei canali" | `filesDir/fvp_my_channels.preferences_pb` | **persi** |
| contenuti protetti / PIN | `filesDir/fvp_protected_content.preferences_pb` | **persi** (il PIN non entra mai nel backup) |
| ordinamenti di categoria | `fvp_sort` (DataStore) | **persi**: si riparte da "Data" |
| copia delle liste M3U, indice, **storico delle date** | `filesDir/m3u_*.json`, `m3u_novelty_*.json` | **perse**: la baseline viene ricreata, nessuna voce diventa "novità" |
| `.fvpbackup` (esportato a mano) | file scelto dall'utente | **contiene** preferiti, I miei canali, nascosti, avanzamento, VPN — **non** credenziali, PIN, storico M3U |
| cache immagini / EPG | `cacheDir` | persa comunque ("Svuota cache" non tocca `filesDir`) |

Se sulla TV c'è un'installazione con dati veri, **esporta prima il backup**
(Impostazioni › Backup) e considera che lo storico M3U non è nel backup:
ripristinato il backup, le liste ripartono da una baseline nuova. Il backup del
sistema Android non aiuta: il manifest ha `android:allowBackup="false"`.

Altre due cose che possono sembrare "dati spariti" e non lo sono:

- cambiare **server o utente** all'accesso cambia la chiave interna di
  preferiti/avanzamento: si vedono vuoti anche se i file sono intatti (per la
  prova questo non capita, `demo`/`demo` è fisso);
- la build locale ha `versionCode` **1**; se sulla TV c'è già una build di debug
  con `versionCode` più alto (per esempio un APK di CI, che usa il numero di
  esecuzione) `adb install` risponde `INSTALL_FAILED_VERSION_DOWNGRADE`:
  in quel caso `adb install -r -d app-debug.apk` (o disinstallare prima).

Sequenza di installazione (sostituisce l'app esistente):

```bash
adb connect 192.168.1.50:5555        # IP della TV
adb devices                          # deve comparire "device"

# 1) controlla cosa c'è adesso (nome versione e data di installazione)
adb shell dumpsys package it.felixvision.tv | grep -E "versionName|firstInstallTime" | head

# 2) se l'app viene da una release, va rimossa: i dati vengono cancellati
adb uninstall it.felixvision.tv

# 3) installa la build di prova e avviala
adb install apps/android-tv/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n it.felixvision.tv/.MainActivity
```

Per tornare indietro: disinstallare la build di debug e reinstallare l'APK
`FelixVP.apk` da `iFelice/felixvp-releases` (o dal backup locale dell'APK di
release); il canale di release resta valido solo fra APK firmati con la chiave
`felixvp`.

---

## 2. La lista di prova

### 2.1 Dove metterla in rete

Una lista **locale** servita in LAN, così il contenuto si modifica senza
ricompilare (l'APK punta sempre allo stesso indirizzo):

```bash
mkdir -p ~/fvp-liste
cd ~/fvp-liste
# il file si chiama test.m3u8: il nome (senza estensione) è quello che compare
# in Impostazioni › Account e nelle righe d'errore
python3 -m http.server 8080 --bind 0.0.0.0
```

Dalla TV l'indirizzo è `http://192.168.1.50:8080/test.m3u8` (sostituire
`192.168.1.50` con l'IP LAN del Mac: **non** `localhost`, che per la TV è la TV
stessa). Il traffico in chiaro `http://` è ammesso
(`res/xml/network_security_config.xml`). Verifica dal Mac:

```bash
curl -s http://192.168.1.50:8080/test.m3u8 | head -3
```

Attenzione: `FVP_M3U_URL` deve contenere **questo** indirizzo, con questo nome e
questa porta, già al momento della build (§1). Non serve una lista reale né un
account: i video non vengono riprodotti in questa prova.

### 2.2 Versione 1 — baseline (8 voci, 3 categorie)

Il file `~/fvp-liste/test.m3u8` contiene esattamente questo testo. L'ordine del
file è **volutamente diverso** dall'ordine per data, e una voce per categoria è
**senza data**: serve a vedere i tre casi dell'ordinamento.

```text
#EXTM3U
#EXTINF:-1 tvg-id="az-3" group-title="Azione",Azione senza data
http://192.168.1.50:8080/video/az-3.mp4
#EXTINF:-1 tvg-id="az-1" tvg-published="1530403200" group-title="Azione",Azione 2018
http://192.168.1.50:8080/video/az-1.mp4
#EXTINF:-1 tvg-id="az-2" tvg-published="1708387200" group-title="Azione",Azione 2024
http://192.168.1.50:8080/video/az-2.mp4
#EXTINF:-1 tvg-id="co-3" group-title="Commedia",Commedia senza data
http://192.168.1.50:8080/video/co-3.mp4
#EXTINF:-1 tvg-id="co-1" tvg-published="1551398400" group-title="Commedia",Commedia 2019
http://192.168.1.50:8080/video/co-1.mp4
#EXTINF:-1 tvg-id="co-2" tvg-added="1748563200" group-title="Commedia",Commedia 2025
http://192.168.1.50:8080/video/co-2.mp4
#EXTINF:-1 tvg-id="doc-2" tvg-added="1622505600" group-title="Documentari",Documentario 2021
http://192.168.1.50:8080/video/doc-2.mp4
#EXTINF:-1 tvg-id="doc-1" tvg-published="1649548800" group-title="Documentari",Documentario 2022
http://192.168.1.50:8080/video/doc-1.mp4
```

Con **8 voci** la prima lettura crea la baseline da sola; sotto le 3 voci
l'app chiede una conferma esplicita ("Crea la base di riferimento") e fino ad
allora non scrive niente, quindi non scendere sotto le 3.

Date usate (epoch UTC in secondi, formato concordato):

| Voce | `tvg-published` | `tvg-added` | Data usata in categoria |
|---|---|---|---|
| Azione senza data | — | — | nessuna (in fondo) |
| Azione 2018 | 1530403200 (2018-07-01) | — | 2018-07-01 |
| Azione 2024 | 1708387200 (2024-02-20) | — | 2024-02-20 |
| Commedia senza data | — | — | nessuna (in fondo) |
| Commedia 2019 | 1551398400 (2019-03-01) | — | 2019-03-01 |
| Commedia 2025 | — | 1748563200 (2025-05-30) | 2025-05-30 |
| Documentario 2021 | — | 1622505600 (2021-06-01) | 2021-06-01 |
| Documentario 2022 | 1649548800 (2022-04-10) | — | 2022-04-10 |

### 2.3 Versione 2 — si aggiungono due voci

Il passaggio interessante è questo: **due voci nuove**, inserite in **fondo al
file** e in **categorie diverse**, con date di pubblicazione "sbagliate" di
proposito.

- `Azione inserita oggi` è **pubblicata nel 1994** ma inserita oggi: in NOVITÀ
  sta **prima**, nella categoria Azione sta **in fondo ai film con data**;
- `Commedia inserita ieri` è **pubblicata nel 2026** ma inserita ieri: in
  categoria Commedia sta **prima**, in NOVITÀ sta **dopo** l'altra.

Aggiungere in fondo al file (dopo `Documentario 2022`):

```text
#EXTINF:-1 tvg-id="az-4" tvg-published="779932800" tvg-added="1796601600" group-title="Azione",Azione inserita oggi
http://192.168.1.50:8080/video/az-4.mp4
#EXTINF:-1 tvg-id="co-4" tvg-published="1795132800" tvg-added="1796515200" group-title="Commedia",Commedia inserita ieri
http://192.168.1.50:8080/video/co-4.mp4
```

| Voce | `tvg-published` | `tvg-added` | Effetto |
|---|---|---|---|
| Azione inserita oggi | 779932800 (1994-09-19) | 1796601600 (2026-12-07) | **1ª in NOVITÀ**, penultima in Azione con "Data" |
| Commedia inserita ieri | 1795132800 (2026-11-20) | 1796515200 (2026-12-06) | **2ª in NOVITÀ**, 1ª in Commedia con "Data" |

Se la TV ha una data molto anteriore al 2026-12-07, quei due valori risultano
nel futuro oltre i 30 giorni e vengono **ignorati** (regola `M3uDates`): la voce
resta comunque una novità (l'idoneità è insiemistica, non temporale) ma ordina
per primo avvistamento. In quel caso rigenera i due valori con `date +%s` (oggi)
e `date -v-1d +%s` su macOS (`date -d yesterday +%s` su Linux).

### 2.4 Cosa deve restare fuori dalla prova

- **Nessuna lista reale** nell'APK di prova: `FVP_M3U_URL` contiene solo
  l'indirizzo locale;
- **nessun server, utente o password veri** nella lista, nei comandi o nelle
  schermate: solo `192.168.1.50` e l'account `demo`/`demo` del mock;
- **non** premere "Aggiorna" in Impostazioni › App (§1).

---

## 3. Allestimento (una volta sola)

1. Sul Mac, due terminali nella radice del repository:

   ```bash
   npm run mock:xtream:visual     # catalogo Xtream finto su 0.0.0.0:3333
   ```

   e, nella cartella delle liste, `python3 -m http.server 8080 --bind 0.0.0.0`
   (§2.1).

2. Sulla TV: installa la build di prova (§1.2) e avviala.
3. Accesso: **Server** `http://192.168.1.50:3333`, **Utente** `demo`,
   **Password** `demo` → Accedi. Deve comparire il catalogo (144 film, 220
   canali, 42 serie).
4. Impostazioni › Account: sotto l'account Xtream deve esserci la riga delle
   liste M3U, con la riga di stato del tipo **"N attive su M liste"** (qui
   `1 attive su 1 liste`); "Apri" porta a **Liste M3U**, dove la
   riga è `M1 · test` con l'interruttore **"Mostra"** acceso.
   Se la lista non c'è, l'APK non è stato compilato con `FVP_M3U_URL`: rifai la
   build (§1) — non è un problema dell'app.
5. Svuota i dati della lista, per partire puliti (facoltativo ma consigliato se
   hai già fatto altre prove):

   ```bash
   adb shell run-as it.felixvision.tv ls files      # le righe m3u_… sono lo storico e la copia
   adb shell pm clear it.felixvision.tv    # azzera TUTTO, anche l'accesso
   ```

   `pm clear` riporta l'app alla schermata di accesso: rifai il punto 3.
   (In alternativa: disinstalla e reinstalla, identico.)

---

## 4. Le prove, passo per passo

Legenda: **OK** = tasto centrale del telecomando, **Indietro** = tasto
back/esc, **D-pad** = croce direzionale. Il menu laterale si apre con
**Indietro** dal contenuto (la Freccia sinistra dalla prima colonna porta invece
alla colonna delle categorie); scegliere una voce chiude il menu e porta il focus
nel contenuto. Da menu aperto **Indietro** sulla sezione "Novità" mostra la
conferma di uscita.

### Prova A — baseline: una lista senza novità

| # | Azione (telecomando) | Atteso |
|---|---|---|
| A1 | Menu laterale → **Film** | sezione Film; in alto a sinistra la riga **"Cambia Sorgente"** (ci sono due sorgenti con film) |
| A2 | OK su "Cambia Sorgente" | finestra **"Scegli la sorgente"** con **Xtream** e **Liste M3U**, spunta sulla voce attiva; parte da Xtream |
| A3 | OK su **Liste M3U** | la finestra si chiude, il focus torna su "Cambia Sorgente", accanto al pulsante di ordinamento compare **"Sorgente · Liste M3U"** |
| A4 | Guarda la colonna categorie | **NOVITÀ** in cima, poi **Azione**, **Commedia**, **Documentari** |
| A5 | OK su **NOVITÀ** | **nessun film**: la categoria è vuota perché la lista è stata appena letta (baseline appena creata, nessuna voce è "comparsa dopo") |
| A6 | Con la categoria vuota, **Freccia sinistra** torna alle categorie; OK su **Azione** | 3 film; compare il pulsante **"Ordina: Data"** accanto al conteggio "N / Totale" (nella categoria vuota il pulsante non c'è: da lì si torna alle categorie) |
| A7 | Guarda l'ordine | **Azione 2024**, **Azione 2018**, **Azione senza data** (senza data = in fondo, mai in cima) |
| A8 | OK sul pulsante | l'etichetta passa a **"Ordina: Ordine del file"** e l'ordine diventa **Azione senza data**, **Azione 2018**, **Azione 2024**; il focus **resta sul pulsante** e la griglia torna in cima |
| A9 | OK di nuovo sul pulsante | torna a **"Ordina: Data"** con l'ordine di A7 (ciclo a due valori) |
| A10 | OK su **Commedia** | con "Data": **Commedia 2025** (`tvg-added`), **Commedia 2019**, **Commedia senza data** |
| A11 | OK su **Documentari** | con "Data": **Documentario 2022** (2022-04-10), **Documentario 2021** (2021-06-01) — una data presa da `tvg-published`, l'altra da `tvg-added`, nello stesso ordine |
| A12 | Menu → **Novità** (pagina Home) | **nessuna** riga "NOVITÀ LISTE M3U": la riga compare solo con almeno una novità |

Prima della prova A conviene forzare una lettura: **Impostazioni › Catalogo ›
Aggiorna catalogo**. Serve perché le liste vengono rilette solo in automatico
agli orari 08:30 / 14:30 / 18:30 / 22:30 e "Aggiorna catalogo" è l'unico modo
per ignorare la scadenza.

### Prova B — aggiunta di una voce: compare in NOVITÀ

1. Modifica `~/fvp-liste/test.m3u8` aggiungendo le due righe di §2.3.
2. Sulla TV: **Impostazioni › Catalogo › Aggiorna catalogo** (il pulsante dice
   "Aggiornamento…" mentre lavora).
3. Torna in **Film** con la sorgente **Liste M3U** già scelta.

| # | Azione | Atteso |
|---|---|---|
| B1 | OK su **NOVITÀ** | **due** film, in quest'ordine: **Azione inserita oggi**, **Commedia inserita ieri** |
| B2 | Guarda l'intestazione | il pulsante di ordinamento **non c'è** in NOVITÀ (quella categoria non si riordina) |
| B3 | OK su **Azione** | 4 film con "Ordina: Data": **Azione 2024**, **Azione 2018**, **Azione inserita oggi**, **Azione senza data** — la nuova voce è **penultima**, non prima: in categoria conta la **data di pubblicazione** (1994) |
| B4 | OK sul pulsante → "Ordina: Ordine del file" | **Azione senza data**, **Azione 2018**, **Azione 2024**, **Azione inserita oggi** — la nuova voce è **in fondo**, perché è in fondo al file |
| B5 | OK su **Commedia** (torna a "Data" col pulsante) | 4 film: **Commedia inserita ieri** (pubblicata 2026-11-20), **Commedia 2025**, **Commedia 2019**, **Commedia senza data** |
| B6 | Menu → **Novità** (Home) | compare la riga **"NOVITÀ LISTE M3U"**, separata dai recenti Xtream, con le stesse due voci dello stesso ordine di B1 |

**Il punto della prova**: in NOVITÀ l'ordine è il **primo inserimento**
(`tvg-added`/primo avvistamento), in categoria è la **pubblicazione**. Per
questo "Azione inserita oggi" è **prima in NOVITÀ** e **penultima in Azione**, e
"Commedia inserita ieri" è **prima in Commedia** e **seconda in NOVITÀ**: due
ordini diversi sulle stesse voci, nessuna voce spostata.

### Prova C — la voce resta nella sua categoria

| # | Azione | Atteso |
|---|---|---|
| C1 | In **Azione** | "Azione inserita oggi" è **presente** nella sua categoria (B3/B4), non solo in NOVITÀ |
| C2 | In **Commedia** | "Commedia inserita ieri" è **presente** (B5) |
| C3 | Menu → **Cerca**, almeno 2 lettere (es. `Azione inserita`) | il film si trova: NOVITÀ è una **vista in più**, non uno spostamento. (La ricerca usa il catalogo di **tutte** le sorgenti: cercare `Azione inserita oggi` intero va bene, `az` da solo no: sotto 2 caratteri non cerca) |
| C4 | Home → **Novità** | le due voci compaiono nella riga M3U; le stesse voci sono ancora nelle categorie (C1, C2) |
| C5 | OK su una delle due voci in NOVITÀ | parte il player **direttamente** (le voci M3U non hanno scheda di dettaglio); Indietro chiude |

Se il file di prova non ha video raggiungibili il player mostrerà un errore di
rete: è atteso e **non** riguarda questa verifica (contano ordine, presenze e
storico).

### Prova D — riavvio

1. Chiudi l'app: `adb shell am force-stop it.felixvision.tv`
2. Riapri: `adb shell am start -n it.felixvision.tv/.MainActivity`
3. L'app torna al catalogo (le credenziali sono salvate) oppure alla schermata
   di accesso se hai fatto `pm clear`: in quel caso riaccedi con `demo`/`demo`.

**Cosa aspettarsi dopo il riavvio (comportamento attuale della build sotto
prova).** All'avvio la lista viene servita dalla **copia su disco**
(`filesDir/m3u_<hash>.json`) senza riscaricarla, perché la copia è ancora valida
fino al primo orario 08:30/14:30/18:30/22:30. L'indice delle date invece si
costruisce **solo** dentro il ramo di download riuscito
(`M3uSourceService.playlist` → `refreshDates`): dopo un riavvio, finché non c'è
una nuova lettura, il catalogo M3U è **senza date**. Quindi:

| # | Verifica | Atteso |
|---|---|---|
| D1 | Film → Liste M3U → **NOVITÀ** | **vuota** subito dopo il riavvio: nessuna data in memoria, quindi nessuna voce idonea |
| D2 | **Azione** / **Commedia** | il pulsante mostra l'ordine **salvato** ("Ordina: Data" o "Ordine del file"), ma con "Data" e nessuna data disponibile le voci sono in **ordine del file** (le voci senza data vanno in fondo, nell'ordine della lista) |
| D3 | **Impostazioni › Catalogo › Aggiorna catalogo** | riscarica la lista: l'indice delle date torna, le novità ricompaiono |
| D4 | Film → **NOVITÀ** | di nuovo le **due** voci, **stesso ordine** di B1: la baseline è su disco (`m3u_novelty_*.json`), quindi il riavvio non ha reso nuove le voci già note |
| D5 | **Azione** con "Data" | torna l'ordine di B3: **Azione 2024**, **Azione 2018**, **Azione inserita oggi**, **Azione senza data** |
| D6 | **Commedia** | ordine **indipendente** da Azione, quello lasciato nella prova B: le chiavi sono separate (`vod_m3u_<sourceId>_<categoria>`) |
| D7 | Impostazioni › Account › **Liste M3U** | **nessuna** sezione "Storico delle date": non c'è niente da confermare |
| D8 | Home → **Novità** | dopo D3 la riga "NOVITÀ LISTE M3U" è di nuovo presente con le stesse due voci |
| D9 | (facoltativo, §5) | in `files/` ci sono `m3u_novelty_*.json` e `m3u_<hash>.json`; la data di modifica dello storico cambia solo dopo una lettura riuscita (D3), non al riavvio |

D1/D2 sono il punto da **riportare**: lo storico è persistente (le novità
tornano identiche dopo la rilettura, D4), ma l'ordinamento per data e la
categoria NOVITÀ restano vuoti/senza date fino alla prima rilettura della lista
dopo l'avvio. Se il comportamento atteso è "le date si vedono subito, anche a
freddo", serve una modifica (ricostruire l'indice delle date anche quando la
lista arriva dalla copia su disco) — **non** è un problema della prova.

**Nota sugli orari**: se il riavvio cade dopo uno degli orari 08:30/14:30/18:30/
22:30, la lista viene riletta subito all'apertura (`M3uRefreshSchedule`), quindi
D1/D2 non si vedono: si passa direttamente a D4.

### Prova E — telecomando, in dettaglio

| # | Azione | Atteso |
|---|---|---|
| E1 | Dal contenuto, **Freccia sinistra** su una copertina della **prima colonna** | il focus va alla colonna delle categorie (sulla prima colonna, non "salta" alla seconda: la gestione è solo alla pressione) |
| E2 | **Freccia destra** dalla colonna categorie | il focus entra nella prima copertina della categoria |
| E3 | **Freccia su** dalla **prima riga** della griglia | il focus sale sul **pulsante di ordinamento** (non esce dalla sezione) |
| E4 | OK sul pulsante, poi **Freccia giù** | il focus va sulla **prima copertina** della categoria |
| E5 | **Pressione lunga** (≥ 0,6 s) su una copertina M3U | si apre il menu della card (preferiti/riprendi); **non** parte il video e il focus non si perde |
| E6 | **Indietro** con il menu aperto | il menu si chiude e il focus torna sulla copertina su cui eri |
| E7 | **Indietro** dal contenuto | si apre il menu laterale, con il focus sulla sezione attiva (Film) |
| E8 | **Indietro** sul menu con "Novità" selezionata | chiede conferma di uscita; un secondo Indietro esce, "Annulla" chiude la conferma e riporta il focus al menu |
| E9 | In **NOVITÀ** (Film), OK su una voce | player a schermo intero, **senza** scheda di dettaglio; Indietro chiude il player e torna al catalogo con il focus dove era |
| E10 | Testi lunghi | "Sorgente · Liste M3U" e le etichette "Ordina: Ordine del file" **non** vengono troncate né sovrapposte; con interfaccia **Grande** (Impostazioni › Aspetto) restano leggibili |

Nota: la pressione lunga è riconosciuta in tre modi (flag `FLAG_LONG_PRESS`,
`repeatCount > 0`, oppure rilascio dopo 600 ms). Su alcuni telecomandi il tasto
OK ripetuto genera `repeatCount > 0`: se il menu si apre tenendo premuto, è
normale. Il tasto **Menu** (o il tasto "Y" di alcuni pad) apre lo stesso menu
alla prima pressione.

### Prova F (facoltativa, distruttiva solo per lo storico di prova)

Da fare **solo alla fine**, sapendo che agisce sulla lista di prova.

| # | Azione | Atteso |
|---|---|---|
| F1 | Lascia nel file solo **3 voci** (`az-1`, `az-2`, `co-1`: meno della metà delle 10 note) e premi **Aggiorna catalogo** | Impostazioni › Account › Liste M3U mostra la sezione **"Storico delle date"** con la riga `M1 · test`, stato "La lista è passata da 10 a 3 voci…" e il pulsante **"Conferma la riduzione"** |
| F2 | Leggi il riquadro prima di confermare | dice quante voci **mai viste** entrano in Novità e quante già note restano nello storico come "sparite"; **niente** viene cancellato |
| F3 | OK su **"Conferma la riduzione"** | la sezione sparisce, lo storico resta, la lista mostra 3 film |
| F4 | Rimetti le 8 voci di §2.2 (e le due di §2.3) e premi **Aggiorna catalogo** | le voci **già note** tornano nella loro categoria **senza** entrare in NOVITÀ; in NOVITÀ restano solo le due di §2.3, che erano comparse dopo la baseline: la conferma non le ha cancellate |
| F5 | (solo se vuoi vedere l'orologio indietro) porta l'orologio della TV **2 giorni avanti**, premi Aggiorna catalogo, poi riportalo **indietro** e premi di nuovo Aggiorna | compare la riga con **"Riallinea all'ora della TV"**; il riallineamento non cancella e non modifica le date già salvate |

---

## 5. Come raccogliere le prove

```bash
# schermate (una per passo: NOVITÀ, Azione con "Data", Azione con "Ordine del file", Home)
adb exec-out screencap -p > passi/film-novita.png

# file dello storico e della copia della lista (build debug)
adb shell run-as it.felixvision.tv ls -l files    # cercare le righe m3u_…
adb shell run-as it.felixvision.tv cat files/m3u_novelty_<nome>_<hash>.json > storico.json
```

Nello storico (`m3u_novelty_*.json`): le 8 voci della baseline hanno
`"baseline": true`, le due aggiunte `"baseline": false` con `firstSeenAtMillis`
dell'ora della lettura. È la prova che l'idoneità a NOVITÀ viene dal confronto
con la baseline e non da una data dichiarata.

---

## 6. Cosa questa prova **non** copre

| Limite | Perché |
|---|---|
| Modifica dell'indirizzo senza ricompilare | non c'è interfaccia: `FVP_M3U_URL` è di compilazione; cambiare indirizzo = lista nuova (nuova baseline) |
| Rilettura della **sola** lista | "Aggiorna catalogo" rilegge indice e tutte le liste insieme; non esiste un "aggiorna questa lista" |
| Liste reali | non entrano nell'APK di prova e non sono modificabili a runtime; vanno provate con una build compilata con il loro indirizzo |
| Installazione su M3U-only | l'app richiede l'accesso Xtream: senza account non si arriva al catalogo |
| Aggiornamento automatico sopra una release | firme diverse (`felixvp` vs chiave di debug): serve disinstallare, con perdita dei dati (§1.2) |
| Più liste | con un solo indirizzo la categoria unita `m3u_all` non si esercita: serve una lista per ogni indirizzo o un indice (§2.1 di `docs/M3U_NOVITA.md`) |
| Date a freddo (prima rilettura dopo l'avvio) | all'avvio la lista arriva dalla copia su disco e l'indice delle date non viene ricostruito: la Prova D lo descrive come comportamento attuale, non come difetto da correggere in prova |

---

## 7. Esito da riportare

- [ ] A: baseline senza novità, ordine "Data" e "Ordine del file" come nella tabella
- [ ] B: due novità, ordine per inserimento; categorie nell'ordine per pubblicazione
- [ ] C: le stesse voci restano nelle categorie e si trovano in Cerca
- [ ] D: dopo il riavvio lo storico è intatto (novità identiche dopo la rilettura), ordine salvato, nessuna conferma in sospeso; **e** annota se le date/NOVITÀ erano vuote a freddo (D1/D2)
- [ ] E: telecomando (sinistra/destra/su/giù, OK, Indietro, pressione lunga)
- [ ] F (facoltativo): riduzione e orologio indietro con le conferme del pannello
